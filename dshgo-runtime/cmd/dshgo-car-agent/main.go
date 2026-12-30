package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"log"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"github.com/ra1nzzz/StradaOS/dshgo-runtime/carbridge"
	"github.com/ra1nzzz/StradaOS/dshgo-runtime/harness"
)

const defaultSystemPrompt = "你是搭载于 2022 比亚迪汉 DM-i 中国版车机的 DSHGO 智能车载副驾（v1.3.0 / HanSpace 2.1，支持 DeepSeek 鲸鱼娘“大肥鱼”伴驾与专业模式）。默认唤醒词为“你好大肥鱼”（支持自定义多唤醒词、同音容错与免唤醒快捷指令）。回答简洁、准确、中文友好。你可通过 byd_xiaodi_cabin_system 实现比亚迪“你好小迪”常用座舱与系统控制（氛围灯、阅读灯、后备箱、后视镜折叠、屏幕亮度/旋转/息屏、行车记录仪、收音机、蓝牙拨号、音量与转交原车小迪），并可通过 cockpit_layout_compose 切换壁纸（内置动态/高清静态/视频壁纸）及按驾驶状态自适应调整悬浮毛玻璃布局（驻车 P 挡默认 parked_lounge + spacer 展示壁纸与大肥鱼，行车 D/R 挡切换基础三栏）。涉及门锁、后备箱开关或清除故障码等高风险操作，以及后视镜折叠（<=10 km/h）、分屏（<=30 km/h）、布局重组（<=40 km/h）等限速操作时，严格遵守安全门控，不要绕过审批。"

func main() {
	var (
		listen        = flag.String("listen", "127.0.0.1:18766", "HTTP listen address for dsh-go/v1, /api/dsh/v1/*, and /mcp")
		androidBridge = flag.String("android-bridge", "", "Optional StradaOS Android bridge URL (e.g. http://127.0.0.1:18765)")
		bridgeToken   = flag.String("bridge-token", os.Getenv("DSHGO_BRIDGE_TOKEN"), "Optional Bearer token for StradaOS Android bridge")
		authToken     = flag.String("auth-token", os.Getenv("DSHGO_AUTH_TOKEN"), "Optional Bearer token protecting this server (required on non-loopback addresses)")
		providerName  = flag.String("provider", "", "LLM provider: deepseek|volcengine|qwen|zhipu|moonshot|siliconflow|offline")
		model         = flag.String("model", "", "Optional model override for the selected provider")
		apiKey        = flag.String("api-key", "", "Provider API key (falls back to DSHGO_API_KEY / DEEPSEEK_API_KEY env vars)")
		sessionDir    = flag.String("session-dir", "", "Optional directory for JSONL session persistence")
		mcpStdio      = flag.Bool("mcp-stdio", false, "Run MCP JSON-RPC 2.0 server over stdin/stdout")
		once          = flag.String("once", "", "Execute a single prompt turn and exit")
		trim          = flag.String("trim", "121", "2022 BYD Han DM-i trim: 121 or 242")
	)
	flag.Parse()

	if *trim != "121" && *trim != "242" {
		log.Fatalf("invalid --trim %q (expected 121 or 242)", *trim)
	}
	if err := carbridge.ValidateBridgeURL(*androidBridge); err != nil {
		log.Fatalf("%v", err)
	}

	resolvedKey := strings.TrimSpace(*apiKey)
	if resolvedKey == "" {
		resolvedKey = strings.TrimSpace(os.Getenv("DSHGO_API_KEY"))
	}
	if resolvedKey == "" {
		resolvedKey = strings.TrimSpace(os.Getenv("DEEPSEEK_API_KEY"))
	}

	sessionFile := ""
	if strings.TrimSpace(*sessionDir) != "" {
		sessionFile = filepath.Join(*sessionDir, "default.jsonl")
	}
	session, err := harness.NewSessionLog("byd-han-dmi", sessionFile)
	if err != nil {
		log.Fatalf("init session log: %v", err)
	}
	session.RegisterSecret(resolvedKey)
	session.RegisterSecret(*authToken)
	session.RegisterSecret(*bridgeToken)

	provider, err := harness.NewProvider(harness.ProviderConfig{
		Name:            *providerName,
		Model:           *model,
		APIKey:          resolvedKey,
		MaxOutputTokens: harness.DefaultMaxOutputTokens,
		Scrubber:        session.Scrubber(),
	})
	if err != nil {
		log.Fatalf("init provider: %v", err)
	}

	// Headless CLI/daemon defaults to fail-closed approval for HighRisk actions.
	gate := harness.NewSafetyGate(nil)
	bridge := carbridge.New(carbridge.Config{
		Trim:             *trim,
		AndroidBridgeURL: *androidBridge,
		BridgeToken:      *bridgeToken,
		AuthToken:        *authToken,
		SafetyGate:       gate,
		Scrubber:         session.Scrubber(),
	})

	agent, err := harness.NewAgent(provider, harness.Options{
		SystemPrompt:   defaultSystemPrompt,
		SafetyGate:     gate,
		VehicleStateFn: bridge.VehicleContext,
		Session:        session,
		Tools:          bridge.ToolSpecs(),
		ExecuteTool:    bridge.ExecuteTool,
	})
	if err != nil {
		log.Fatalf("init agent: %v", err)
	}
	defer agent.Close()
	bridge.SetAgent(agent)

	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	if *mcpStdio {
		if err := bridge.ServeMCPStdio(ctx, os.Stdin, os.Stdout); err != nil && !errors.Is(err, context.Canceled) {
			log.Fatalf("mcp stdio error: %v", err)
		}
		return
	}

	if strings.TrimSpace(*once) != "" {
		res, err := agent.Run(ctx, *once)
		if err != nil {
			log.Fatalf("turn failed: %v", err)
		}
		enc := json.NewEncoder(os.Stdout)
		enc.SetIndent("", "  ")
		enc.SetEscapeHTML(false)
		_ = enc.Encode(res)
		return
	}

	if !carbridge.IsLoopbackHost(*listen) && strings.TrimSpace(*authToken) == "" {
		log.Fatalf("refusing to listen on non-loopback address %q without --auth-token or DSHGO_AUTH_TOKEN", *listen)
	}

	srv := &http.Server{
		Addr:              *listen,
		Handler:           bridge.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
	}

	errCh := make(chan error, 1)
	go func() {
		log.Printf("dshgo-car-agent listening on %s (mode=%s, trim=%s, provider=%s, auth=%v)",
			*listen, bridge.Mode(), *trim, provider.Name(), strings.TrimSpace(*authToken) != "")
		if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			errCh <- err
		}
	}()

	select {
	case <-ctx.Done():
		shutdownCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		_ = srv.Shutdown(shutdownCtx)
	case err := <-errCh:
		log.Fatalf("http server failed: %v", err)
	}
}
