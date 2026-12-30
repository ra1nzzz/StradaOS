package harness

import (
	"context"
	"errors"
	"fmt"
	"math"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

func TestMockSSEToolCallLoop(t *testing.T) {
	var callNum atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if got := r.Header.Get("Authorization"); got != "Bearer test-api-key-123456" {
			t.Errorf("unexpected Authorization header: %q", got)
		}
		w.Header().Set("Content-Type", "text/event-stream")
		flusher, _ := w.(http.Flusher)
		n := callNum.Add(1)
		if n == 1 {
			chunks := []string{
				`{"choices":[{"delta":{"reasoning_content":"用户想"}}]}`,
				`{"choices":[{"delta":{"reasoning_content":"调空调"}}]}`,
				`{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_ac_1","type":"function","function":{"name":"byd_control_","arguments":"{\"power\":true,"}}]}}]}`,
				`{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"ac","arguments":"\"temp_c\":22}"}}]}}],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}`,
			}
			for _, c := range chunks {
				fmt.Fprintf(w, "data: %s\n\n", c)
				flusher.Flush()
			}
			fmt.Fprint(w, "data: [DONE]\n\n")
			return
		}
		chunks := []string{
			`{"choices":[{"delta":{"content":"空调已调至"}}]}`,
			`{"choices":[{"delta":{"content":"22度。"}}],"usage":{"prompt_tokens":20,"completion_tokens":8,"total_tokens":28}}`,
		}
		for _, c := range chunks {
			fmt.Fprintf(w, "data: %s\n\n", c)
			flusher.Flush()
		}
		fmt.Fprint(w, "data: [DONE]\n\n")
	}))
	defer srv.Close()

	sessionPath := filepath.Join(t.TempDir(), "s1.jsonl")
	session, err := NewSessionLog("s1", sessionPath)
	if err != nil {
		t.Fatalf("NewSessionLog: %v", err)
	}
	provider, err := NewProvider(ProviderConfig{
		Name:     "deepseek",
		BaseURL:  srv.URL,
		APIKey:   "test-api-key-123456",
		Scrubber: session.Scrubber(),
	})
	if err != nil {
		t.Fatalf("NewProvider: %v", err)
	}

	var gotEvents []string
	var evMu sync.Mutex
	var execTemp float64
	agent, err := NewAgent(provider, Options{
		Session:      session,
		SystemPrompt: "test-sys",
		EventCallback: func(ev Event) {
			evMu.Lock()
			gotEvents = append(gotEvents, ev.Type)
			evMu.Unlock()
		},
		ExecuteTool: func(_ context.Context, name string, args map[string]any) (map[string]any, error) {
			if name != "byd_control_ac" {
				t.Errorf("unexpected tool: %s", name)
			}
			execTemp = args["temp_c"].(float64)
			return map[string]any{"ok": true, "temp_c": execTemp}, nil
		},
	})
	if err != nil {
		t.Fatalf("NewAgent: %v", err)
	}

	res, err := agent.Run(context.Background(), "空调调到22度")
	if err != nil {
		t.Fatalf("Run failed: %v", err)
	}
	if res.Text != "空调已调至22度。" {
		t.Fatalf("unexpected text: %q", res.Text)
	}
	if res.Reasoning != "用户想调空调" {
		t.Fatalf("unexpected reasoning: %q", res.Reasoning)
	}
	if res.Steps != 2 {
		t.Fatalf("expected 2 steps, got %d", res.Steps)
	}
	if res.Usage.TotalTokens != 43 {
		t.Fatalf("expected total tokens 43, got %d", res.Usage.TotalTokens)
	}
	if execTemp != 22 {
		t.Fatalf("expected execTemp 22, got %v", execTemp)
	}
	if len(agent.History()) != 5 { // system + user + assistant(tool_call) + tool + assistant
		t.Fatalf("expected 5 committed messages, got %d", len(agent.History()))
	}

	// Verify reload from JSONL preserves committed history.
	reloaded, err := NewSessionLog("s1", sessionPath)
	if err != nil {
		t.Fatalf("reload session: %v", err)
	}
	if len(reloaded.History()) != 5 {
		t.Fatalf("expected 5 reloaded messages, got %d", len(reloaded.History()))
	}
}

func TestFailedTurnRollback(t *testing.T) {
	var callNum atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		n := callNum.Add(1)
		if n == 1 {
			w.Header().Set("Content-Type", "text/event-stream")
			fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"content\":\"第一轮成功\"}}]}\n\n")
			fmt.Fprint(w, "data: [DONE]\n\n")
			return
		}
		if n == 2 {
			w.Header().Set("Content-Type", "text/event-stream")
			fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c2\",\"function\":{\"name\":\"byd_query_vehicle_status\",\"arguments\":\"{}\"}}]}}]}\n\n")
			fmt.Fprint(w, "data: [DONE]\n\n")
			return
		}
		w.WriteHeader(http.StatusInternalServerError)
		fmt.Fprint(w, "upstream failure sk-secret1234567890abcdef")
	}))
	defer srv.Close()

	sessionPath := filepath.Join(t.TempDir(), "rollback.jsonl")
	session, err := NewSessionLog("rb", sessionPath)
	if err != nil {
		t.Fatalf("NewSessionLog: %v", err)
	}
	provider, err := NewProvider(ProviderConfig{
		Name:     "deepseek",
		BaseURL:  srv.URL,
		APIKey:   "sk-providerkey1234567890",
		Scrubber: session.Scrubber(),
	})
	if err != nil {
		t.Fatalf("NewProvider: %v", err)
	}
	agent, _ := NewAgent(provider, Options{
		Session: session,
		ExecuteTool: func(_ context.Context, _ string, _ map[string]any) (map[string]any, error) {
			return map[string]any{"ok": true}, nil
		},
	})

	if _, err := agent.Run(context.Background(), "你好"); err != nil {
		t.Fatalf("turn 1 failed: %v", err)
	}
	committedBefore := len(agent.History())
	if committedBefore != 2 {
		t.Fatalf("expected 2 messages after turn 1, got %d", committedBefore)
	}

	_, err = agent.Run(context.Background(), "查状态")
	if err == nil {
		t.Fatalf("expected turn 2 to fail")
	}
	if strings.Contains(err.Error(), "sk-secret1234567890abcdef") {
		t.Fatalf("API key leaked in error: %v", err)
	}
	if len(agent.History()) != committedBefore {
		t.Fatalf("failed turn polluted history: got %d want %d", len(agent.History()), committedBefore)
	}
	raw, _ := os.ReadFile(sessionPath)
	if strings.Contains(string(raw), "查状态") {
		t.Fatalf("failed turn persisted to JSONL: %s", string(raw))
	}
}

func TestErrBusyAndCancel(t *testing.T) {
	started := make(chan struct{})
	release := make(chan struct{})
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		close(started)
		select {
		case <-release:
		case <-r.Context().Done():
		}
	}))
	defer srv.Close()
	defer close(release)

	provider, _ := NewProvider(ProviderConfig{
		Name:    "qwen",
		BaseURL: srv.URL,
		APIKey:  "sk-qwenkey1234567890",
	})
	agent, _ := NewAgent(provider, Options{Deadline: 5 * time.Second})

	errCh := make(chan error, 1)
	go func() {
		_, err := agent.Run(context.Background(), "慢请求")
		errCh <- err
	}()

	<-started
	if _, err := agent.Run(context.Background(), "并发请求"); !errors.Is(err, ErrBusy) {
		t.Fatalf("expected ErrBusy, got %v", err)
	}
	if err := agent.Reset(); !errors.Is(err, ErrBusy) {
		t.Fatalf("expected ErrBusy on Reset, got %v", err)
	}
	agent.Cancel()
	if err := <-errCh; err == nil {
		t.Fatalf("expected cancelled turn to return error")
	}
	if len(agent.History()) != 0 {
		t.Fatalf("cancelled turn should roll back, got %d messages", len(agent.History()))
	}
}

func TestCredentialScrubbing(t *testing.T) {
	sessionPath := filepath.Join(t.TempDir(), "scrub.jsonl")
	s, err := NewSessionLog("scrub", sessionPath)
	if err != nil {
		t.Fatalf("NewSessionLog: %v", err)
	}
	customSecret := "my-ultra-secret-token-xyz987"
	s.RegisterSecret(customSecret)

	s.BeginTurn()
	s.Stage(Message{
		Role:             "user",
		Content:          "key=" + customSecret + " sk-1234567890abcdefghijkl Bearer abcdef1234567890",
		ReasoningContent: "ark-abcdefghij1234567890 api_key=\"secretvalue123456\"",
	})
	if err := s.Commit(); err != nil {
		t.Fatalf("Commit: %v", err)
	}
	ev := s.AppendEvent(Event{
		Type:    "tool_end",
		Content: "Authorization: Bearer supersecrettoken99",
		Result:  map[string]any{"api_key": "rawsecret", "note": "saw " + customSecret},
	})

	disk, _ := os.ReadFile(sessionPath)
	combined := string(disk) + fmt.Sprintf("%v", ev)
	for _, leak := range []string{
		customSecret,
		"sk-1234567890abcdefghijkl",
		"abcdef1234567890",
		"ark-abcdefghij1234567890",
		"secretvalue123456",
		"supersecrettoken99",
		"rawsecret",
	} {
		if strings.Contains(combined, leak) {
			t.Fatalf("secret %q leaked in scrubbed output: %s", leak, combined)
		}
	}
}

func TestSafetyGateHighRiskSpeedAndApproval(t *testing.T) {
	// 1. Speed > 1.0 km/h always rejects even when approvalFn would approve.
	gate := NewSafetyGate(func(_ context.Context, _ ApprovalRequest) (bool, error) {
		return true, nil
	})
	for _, tool := range []string{"byd_control_door_lock", "obd_clear_dtc"} {
		dec := gate.Evaluate(context.Background(), tool, map[string]any{"action": "unlock"}, VehicleContext{SpeedKmh: 2.5, Gear: "D"})
		if dec.Allowed {
			t.Fatalf("%s must be rejected when speed > 1.0 km/h", tool)
		}
	}
	decClear := gate.Evaluate(context.Background(), "obd_diagnose_health", map[string]any{"action": "clear_dtc"}, VehicleContext{SpeedKmh: 5.0, Gear: "D"})
	if decClear.Allowed || decClear.Tier != HighRisk {
		t.Fatalf("obd_diagnose_health(clear_dtc) must be HighRisk and blocked while moving")
	}

	// 2. Parked with nil approval callback -> fail-closed.
	nilGate := NewSafetyGate(nil)
	if dec := nilGate.Evaluate(context.Background(), "byd_control_door_lock", map[string]any{"action": "unlock"}, VehicleContext{SpeedKmh: 0, Gear: "P"}); dec.Allowed {
		t.Fatalf("expected fail-closed when approvalFn is nil")
	}

	// 3. Parked with deny -> rejected.
	denyGate := NewSafetyGate(func(_ context.Context, _ ApprovalRequest) (bool, error) { return false, nil })
	if dec := denyGate.Evaluate(context.Background(), "byd_control_door_lock", map[string]any{"action": "unlock"}, VehicleContext{SpeedKmh: 0, Gear: "P"}); dec.Allowed {
		t.Fatalf("expected deny to block")
	}

	// 4. Parked with timeout -> fail-closed.
	timeoutGate := NewSafetyGate(func(ctx context.Context, _ ApprovalRequest) (bool, error) {
		<-ctx.Done()
		return true, ctx.Err()
	})
	timeoutGate.SetApprovalTimeout(50 * time.Millisecond)
	dec := timeoutGate.Evaluate(context.Background(), "obd_clear_dtc", map[string]any{}, VehicleContext{SpeedKmh: 0, Gear: "P"})
	if dec.Allowed || !strings.Contains(dec.Reason, "超时") {
		t.Fatalf("expected timeout fail-closed, got %+v", dec)
	}

	// 5. Parked with approve -> allowed.
	dec = gate.Evaluate(context.Background(), "byd_control_door_lock", map[string]any{"action": "lock"}, VehicleContext{SpeedKmh: 0, Gear: "P"})
	if !dec.Allowed || !dec.Approved || !dec.RequiresApproval {
		t.Fatalf("expected parked approved door lock to succeed, got %+v", dec)
	}
}

func TestSafetyGateCabinDowngradeHighSpeed(t *testing.T) {
	gate := NewSafetyGate(nil)
	dec := gate.Evaluate(context.Background(), "byd_control_windows_sunroof", map[string]any{
		"target":     "all",
		"action":     "open",
		"window_pct": 100,
	}, VehicleContext{SpeedKmh: 95, Gear: "D"})
	if !dec.Allowed || !dec.Downgraded {
		t.Fatalf("expected downgrade at 95 km/h, got %+v", dec)
	}
	if dec.EffectiveArgs["action"] != "ventilate" || dec.EffectiveArgs["window_pct"] != 15.0 {
		t.Fatalf("unexpected effective args after downgrade: %+v", dec.EffectiveArgs)
	}
	if dec.Warning == "" {
		t.Fatalf("expected warning message on downgrade")
	}

	// Low speed keeps full open untouched.
	decLow := gate.Evaluate(context.Background(), "byd_control_windows_sunroof", map[string]any{
		"target":     "windows",
		"action":     "open",
		"window_pct": 100,
	}, VehicleContext{SpeedKmh: 40, Gear: "D"})
	if decLow.Downgraded || decLow.EffectiveArgs["action"] != "open" {
		t.Fatalf("expected no downgrade at 40 km/h, got %+v", decLow)
	}
}

func TestOfflineChineseIntentFallback(t *testing.T) {
	provider, err := NewProvider(ProviderConfig{Name: "deepseek", APIKey: ""})
	if err != nil {
		t.Fatalf("NewProvider: %v", err)
	}
	if provider.Name() != "offline" {
		t.Fatalf("expected offline fallback with empty API key, got %s", provider.Name())
	}

	cases := []struct {
		prompt string
		tool   string
	}{
		{"把空调调到23度", "byd_control_ac"},
		{"查一下剩余电量和胎压", "byd_query_vehicle_status"},
		{"导航去北京南站", "china_navigate"},
		{"帮我解锁车门", "byd_control_door_lock"},
		{"开启午休模式", "dshgo_scene_macro"},
		{"清除故障码", "obd_diagnose_health"},
		{"查看最近行程和实际续航", "byd_trip_energy_ledger"},
		{"trip stats", "byd_trip_energy_ledger"},
		{"开启哨兵模式", "byd_sentry_guardian"},
		{"12V状态", "byd_sentry_guardian"},
		{"arm sentry", "byd_sentry_guardian"},
		{"预览遥测 企业微信", "byd_telemetry_push"},
		{"push telemetry home assistant", "byd_telemetry_push"},
		{"导航音乐分屏", "byd_split_interconnect"},
		{"打开DiPlay", "byd_split_interconnect"},
		{"split screen", "byd_split_interconnect"},
		{"放大地图", "cockpit_layout_compose"},
		{"恢复默认三栏", "cockpit_layout_compose"},
		{"极客三电", "cockpit_layout_compose"},
		{"大肥鱼伴驾", "cockpit_layout_compose"},
		{"撤销布局", "cockpit_layout_compose"},
		{"nav focus", "cockpit_layout_compose"},
		{"开启鲸鱼娘", "whale_persona_voice"},
		{"专业模式", "whale_persona_voice"},
		{"停止播报", "whale_persona_voice"},
		{"你胖了", "whale_persona_voice"},
		{"stop talking", "whale_persona_voice"},
		{"驻车休憩", "cockpit_layout_compose"},
		{"parked lounge", "cockpit_layout_compose"},
		{"驾驶态自适应", "cockpit_layout_compose"},
		{"切换星海壁纸", "cockpit_layout_compose"},
		{"把唤醒词改成你好小鲸", "whale_persona_voice"},
		{"唤醒词设置", "whale_persona_voice"},
		{"你好大肥鱼把氛围灯改成蓝色80%", "byd_xiaodi_cabin_system"},
		{"打开后备箱", "byd_xiaodi_cabin_system"},
		{"折叠后视镜", "byd_xiaodi_cabin_system"},
		{"行车记录仪抓拍", "byd_xiaodi_cabin_system"},
		{"打开收音机", "byd_xiaodi_cabin_system"},
		{"转交小迪", "byd_xiaodi_cabin_system"},
		{"你好大肥鱼把空调调到22度", "byd_control_ac"},
	}
	for _, tc := range cases {
		agent, _ := NewAgent(provider, Options{
			SafetyGate: NewSafetyGate(func(_ context.Context, _ ApprovalRequest) (bool, error) { return true, nil }),
			ExecuteTool: func(_ context.Context, name string, _ map[string]any) (map[string]any, error) {
				return map[string]any{"ok": true, "summary": "已执行:" + name}, nil
			},
		})
		res, err := agent.Run(context.Background(), tc.prompt)
		if err != nil {
			t.Fatalf("prompt %q failed: %v", tc.prompt, err)
		}
		if len(res.ToolCalls) != 1 || res.ToolCalls[0].Name != tc.tool {
			t.Fatalf("prompt %q expected tool %s, got %+v", tc.prompt, tc.tool, res.ToolCalls)
		}
		if !strings.Contains(res.Text, tc.tool) {
			t.Fatalf("expected summary referencing %s, got %q", tc.tool, res.Text)
		}
	}
}

func TestSafetyGateWave2Rules(t *testing.T) {
	gate := NewSafetyGate(nil)

	if dec := gate.Evaluate(context.Background(), "byd_trip_energy_ledger", map[string]any{}, VehicleContext{SpeedKmh: 90}); !dec.Allowed || dec.Tier != SafeRead {
		t.Fatalf("expected trip ledger SafeRead allowed, got %+v", dec)
	}
	if dec := gate.Evaluate(context.Background(), "byd_sentry_guardian", map[string]any{"action": "status"}, VehicleContext{SpeedKmh: 0}); dec.Tier != SafeRead {
		t.Fatalf("expected sentry status SafeRead, got %+v", dec)
	}
	if dec := gate.Evaluate(context.Background(), "byd_sentry_guardian", map[string]any{"action": "arm"}, VehicleContext{SpeedKmh: 0}); dec.Tier != CabinActuation {
		t.Fatalf("expected sentry arm CabinActuation, got %+v", dec)
	}
	if dec := gate.Evaluate(context.Background(), "byd_telemetry_push", map[string]any{"action": "preview"}, VehicleContext{SpeedKmh: 0}); dec.Tier != SafeRead {
		t.Fatalf("expected telemetry preview SafeRead, got %+v", dec)
	}
	if dec := gate.Evaluate(context.Background(), "byd_telemetry_push", map[string]any{"action": "push"}, VehicleContext{SpeedKmh: 0}); dec.Tier != CabinActuation {
		t.Fatalf("expected telemetry push CabinActuation, got %+v", dec)
	}
	if dec := gate.Evaluate(context.Background(), "byd_split_interconnect", map[string]any{"action": "detect"}, VehicleContext{SpeedKmh: 80}); !dec.Allowed || dec.Tier != SafeRead {
		t.Fatalf("expected split detect SafeRead allowed, got %+v", dec)
	}
	if dec := gate.Evaluate(context.Background(), "byd_split_interconnect", map[string]any{"action": "split_screen"}, VehicleContext{SpeedKmh: 30}); !dec.Allowed || dec.Tier != CabinActuation {
		t.Fatalf("expected split_screen allowed at 30 km/h, got %+v", dec)
	}
	if dec := gate.Evaluate(context.Background(), "byd_split_interconnect", map[string]any{"action": "split_screen"}, VehicleContext{SpeedKmh: 31}); dec.Allowed || !strings.Contains(dec.Reason, "30 km/h") {
		t.Fatalf("expected split_screen blocked > 30 km/h, got %+v", dec)
	}
}

func TestSafetyGateHanSpace2Rules(t *testing.T) {
	gate := NewSafetyGate(nil)

	for _, readAction := range []string{"", "get", "list_presets"} {
		dec := gate.Evaluate(context.Background(), "cockpit_layout_compose", map[string]any{"action": readAction}, VehicleContext{SpeedKmh: 120})
		if !dec.Allowed || dec.Tier != SafeRead {
			t.Fatalf("layout action %q expected SafeRead allowed, got %+v", readAction, dec)
		}
	}
	for _, alwaysAllowed := range []string{"preset", "reset", "undo"} {
		dec := gate.Evaluate(context.Background(), "cockpit_layout_compose", map[string]any{"action": alwaysAllowed, "preset_id": "nav_focus"}, VehicleContext{SpeedKmh: 120})
		if !dec.Allowed || dec.Tier != CabinActuation {
			t.Fatalf("layout action %q must stay allowed at 120 km/h, got %+v", alwaysAllowed, dec)
		}
	}
	if dec := gate.Evaluate(context.Background(), "cockpit_layout_compose", map[string]any{"action": "compose"}, VehicleContext{SpeedKmh: 40}); !dec.Allowed {
		t.Fatalf("expected compose allowed at 40 km/h, got %+v", dec)
	}
	if dec := gate.Evaluate(context.Background(), "cockpit_layout_compose", map[string]any{"action": "compose"}, VehicleContext{SpeedKmh: 41}); dec.Allowed || !strings.Contains(dec.Reason, "40 km/h") {
		t.Fatalf("expected compose blocked > 40 km/h, got %+v", dec)
	}
	if dec := gate.Evaluate(context.Background(), "cockpit_layout_compose", map[string]any{"action": "compose"}, VehicleContext{SpeedKmh: math.NaN()}); dec.Allowed {
		t.Fatalf("expected compose fail-closed on NaN speed, got %+v", dec)
	}
	if dec := gate.Evaluate(context.Background(), "whale_persona_voice", map[string]any{"action": "status"}, VehicleContext{SpeedKmh: 90}); !dec.Allowed || dec.Tier != SafeRead {
		t.Fatalf("expected whale status SafeRead, got %+v", dec)
	}
	if dec := gate.Evaluate(context.Background(), "whale_persona_voice", map[string]any{"action": "get_wake_config"}, VehicleContext{SpeedKmh: 90}); !dec.Allowed || dec.Tier != SafeRead {
		t.Fatalf("expected get_wake_config SafeRead, got %+v", dec)
	}
	for _, act := range []string{"set_persona", "set_emotion", "voice_mode", "stop_speech", "set_wake_word"} {
		if dec := gate.Evaluate(context.Background(), "whale_persona_voice", map[string]any{"action": act}, VehicleContext{SpeedKmh: 90}); !dec.Allowed || dec.Tier != CabinActuation {
			t.Fatalf("expected whale action %q CabinActuation allowed, got %+v", act, dec)
		}
	}
}

func TestSafetyGateXiaoDiAndV13Rules(t *testing.T) {
	approveGate := NewSafetyGate(func(_ context.Context, _ ApprovalRequest) (bool, error) { return true, nil })
	nilGate := NewSafetyGate(nil)

	// Trunk open/close: HIGH_RISK, <= 3.0 km/h + explicit approval.
	for _, act := range []string{"trunk_open", "trunk_close"} {
		if dec := nilGate.Evaluate(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": act}, VehicleContext{SpeedKmh: 0, Gear: "P"}); dec.Allowed || dec.Tier != HighRisk {
			t.Fatalf("%s must fail-closed without approval handler, got %+v", act, dec)
		}
		if dec := approveGate.Evaluate(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": act}, VehicleContext{SpeedKmh: 3.1, Gear: "D"}); dec.Allowed || dec.Tier != HighRisk {
			t.Fatalf("%s must reject > 3.0 km/h, got %+v", act, dec)
		}
		if dec := approveGate.Evaluate(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": act}, VehicleContext{SpeedKmh: math.NaN(), Gear: "UNKNOWN"}); dec.Allowed {
			t.Fatalf("%s must reject NaN speed, got %+v", act, dec)
		}
		if dec := approveGate.Evaluate(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": act}, VehicleContext{SpeedKmh: 2.0, Gear: "P"}); !dec.Allowed || !dec.Approved {
			t.Fatalf("%s expected allowed at 2.0 km/h with approval, got %+v", act, dec)
		}
	}

	// Mirror fold/unfold: <= 10.0 km/h.
	for _, act := range []string{"mirror_fold", "mirror_unfold"} {
		if dec := nilGate.Evaluate(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": act}, VehicleContext{SpeedKmh: 10.0, Gear: "D"}); !dec.Allowed || dec.Tier != CabinActuation {
			t.Fatalf("%s expected allowed at 10.0 km/h, got %+v", act, dec)
		}
		if dec := nilGate.Evaluate(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": act}, VehicleContext{SpeedKmh: 10.5, Gear: "D"}); dec.Allowed {
			t.Fatalf("%s must reject > 10.0 km/h, got %+v", act, dec)
		}
		if dec := nilGate.Evaluate(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": act}, VehicleContext{SpeedKmh: math.NaN()}); dec.Allowed {
			t.Fatalf("%s must reject NaN speed, got %+v", act, dec)
		}
	}

	// Other XiaoDi actions safe while driving.
	for _, act := range []string{"ambient_light", "cabin_light", "screen_brightness", "screen_rotate", "dashcam_photo", "open_radio", "dial_phone", "set_volume", "handoff_xiaodi"} {
		if dec := nilGate.Evaluate(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": act}, VehicleContext{SpeedKmh: 90, Gear: "D"}); !dec.Allowed || dec.Tier != CabinActuation {
			t.Fatalf("%s expected allowed while driving, got %+v", act, dec)
		}
	}
}

func TestMalformedToolArgsRejected(t *testing.T) {
	var called atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "text/event-stream")
		if called.Add(1) == 1 {
			fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"bad1\",\"function\":{\"name\":\"byd_control_ac\",\"arguments\":\"{not-json\"}}]}}]}\n\n")
		} else {
			fmt.Fprint(w, "data: {\"choices\":[{\"delta\":{\"content\":\"参数有误\"}}]}\n\n")
		}
		fmt.Fprint(w, "data: [DONE]\n\n")
	}))
	defer srv.Close()

	provider, _ := NewProvider(ProviderConfig{Name: "deepseek", BaseURL: srv.URL, APIKey: "sk-malformedtest123456"})
	execCalled := false
	agent, _ := NewAgent(provider, Options{
		ExecuteTool: func(_ context.Context, _ string, _ map[string]any) (map[string]any, error) {
			execCalled = true
			return map[string]any{"ok": true}, nil
		},
	})
	res, err := agent.Run(context.Background(), "调空调")
	if err != nil {
		t.Fatalf("Run failed: %v", err)
	}
	if execCalled {
		t.Fatalf("ExecuteTool must not run on malformed JSON args")
	}
	if len(res.ToolCalls) != 1 || res.ToolCalls[0].Error == "" {
		t.Fatalf("expected tool error record, got %+v", res.ToolCalls)
	}
}
