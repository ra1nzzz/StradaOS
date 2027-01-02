package carbridge

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"math"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/ra1nzzz/StradaOS/dshgo-runtime/harness"
)

func TestTrimSpecsAndAll16Tools(t *testing.T) {
	if TrimSpecs["121"].BatteryKWh != 18.3 || TrimSpecs["121"].MotorCode != "EHS145" || TrimSpecs["121"].FuelLPer100Km != 4.2 {
		t.Fatalf("unexpected 121KM spec: %+v", TrimSpecs["121"])
	}
	if TrimSpecs["242"].BatteryKWh != 37.5 || TrimSpecs["242"].MotorCode != "EHS160" || TrimSpecs["242"].FuelLPer100Km != 4.5 || TrimSpecs["242"].VTOLPowerKW != 6.0 {
		t.Fatalf("unexpected 242KM spec: %+v", TrimSpecs["242"])
	}

	b := New(Config{
		Trim: "242",
		SafetyGate: harness.NewSafetyGate(func(_ context.Context, _ harness.ApprovalRequest) (bool, error) {
			return true, nil
		}),
	})
	if got := len(b.ToolSpecs()); got != 23 {
		t.Fatalf("expected exactly 23 tools, got %d", got)
	}

	// Verify AC clamping & dual zone
	if _, _, err := b.ExecuteToolGated(context.Background(), "byd_control_ac", map[string]any{"temp_c": 12, "zone": "driver", "wind_level": 9}); err != nil {
		t.Fatalf("ac tool failed: %v", err)
	}
	st := b.State()
	if st.AC.DriverTempC != 17 || st.AC.WindLevel != 7 {
		t.Fatalf("expected clamped AC 17C/wind 7, got %+v", st.AC)
	}

	// Seat vent/heat mutual exclusion
	_, _, _ = b.ExecuteToolGated(context.Background(), "byd_control_seat_comfort", map[string]any{"seat": "driver", "heat_level": 2})
	if b.State().Seats.DriverHeat != 2 || b.State().Seats.DriverVent != 0 {
		t.Fatalf("expected heat=2 vent=0, got %+v", b.State().Seats)
	}

	// Window high-speed downgrade
	b.SetSpeedKmh(88, "D")
	_, dec, err := b.ExecuteToolGated(context.Background(), "byd_control_windows_sunroof", map[string]any{"target": "all", "action": "open"})
	if err != nil || !dec.Downgraded {
		t.Fatalf("expected high-speed window downgrade, dec=%+v err=%v", dec, err)
	}
	if b.State().Windows.FL != 15 || b.State().Windows.Sunroof != 15 {
		t.Fatalf("expected windows/sunroof at 15%%, got %+v", b.State().Windows)
	}

	// Scene macro "away" while moving must NOT unlock/toggle door lock (blocked inside macro).
	b.SetDTCs([]string{"P0300"})
	if _, _, err := b.ExecuteToolGated(context.Background(), "obd_diagnose_health", map[string]any{"action": "clear_dtc"}); err == nil {
		t.Fatalf("expected clear_dtc blocked while moving")
	}
	b.SetSpeedKmh(0, "P")
	if _, _, err := b.ExecuteToolGated(context.Background(), "obd_diagnose_health", map[string]any{"action": "clear_dtc"}); err != nil {
		t.Fatalf("expected clear_dtc allowed when parked & approved: %v", err)
	}
	if len(b.State().DTCs) != 0 {
		t.Fatalf("expected DTCs cleared")
	}
}

func TestHTTPEndpointsAndPluginKitView(t *testing.T) {
	gate := harness.NewSafetyGate(func(_ context.Context, _ harness.ApprovalRequest) (bool, error) {
		return true, nil
	})
	b := New(Config{Trim: "121", SafetyGate: gate})
	provider, _ := harness.NewProvider(harness.ProviderConfig{Name: "offline"})
	agent, _ := harness.NewAgent(provider, harness.Options{
		SafetyGate:     gate,
		VehicleStateFn: b.VehicleContext,
		Tools:          b.ToolSpecs(),
		ExecuteTool:    b.ExecuteTool,
	})
	b.SetAgent(agent)

	srv := httptest.NewServer(b.Handler())
	defer srv.Close()

	// 1. capabilities
	resp, err := http.Get(srv.URL + "/dsh-go/v1/capabilities")
	if err != nil || resp.StatusCode != 200 {
		t.Fatalf("capabilities failed: status=%v err=%v", resp.StatusCode, err)
	}
	var caps map[string]any
	_ = json.NewDecoder(resp.Body).Decode(&caps)
	resp.Body.Close()
	if int(caps["toolsCount"].(float64)) != 23 {
		t.Fatalf("expected toolsCount 23, got %v", caps["toolsCount"])
	}
	if caps["version"] != "1.4.0" {
		t.Fatalf("expected version 1.4.0, got %v", caps["version"])
	}
	capMap, ok := caps["capabilities"].(map[string]any)
	if !ok || capMap["memory"] != true || capMap["proactive"] != true || capMap["prompt"] != true || capMap["mcp_callback"] != true {
		t.Fatalf("expected Wave 9 capabilities map, got %#v", caps["capabilities"])
	}
	epMap, ok := caps["endpoints"].(map[string]any)
	if !ok || epMap["memory_recall"] != "/api/dsh/v1/memory/recall" || epMap["proactive_evaluate"] != "/api/dsh/v1/proactive/evaluate" {
		t.Fatalf("expected Wave 9 endpoints map, got %#v", caps["endpoints"])
	}

	// 2. contributions (4 views)
	resp, err = http.Get(srv.URL + "/dsh-go/v1/contributions")
	if err != nil || resp.StatusCode != 200 {
		t.Fatalf("contributions failed: %v", err)
	}
	var contrib struct {
		Views []struct {
			ID string `json:"id"`
		} `json:"views"`
	}
	_ = json.NewDecoder(resp.Body).Decode(&contrib)
	resp.Body.Close()
	if len(contrib.Views) != 4 {
		t.Fatalf("expected 4 contribution views, got %+v", contrib.Views)
	}

	// 3. cockpit, trips, sentry, and layout view schemas
	for _, viewPath := range []string{
		"/dsh-go/v1/views/byd.han.dmi/cockpit",
		"/dsh-go/v1/views/byd.han.dmi/trips",
		"/dsh-go/v1/views/byd.han.dmi/sentry",
		"/dsh-go/v1/views/byd.han.dmi/layout",
	} {
		resp, err = http.Get(srv.URL + viewPath)
		if err != nil || resp.StatusCode != 200 {
			t.Fatalf("%s failed: status=%v err=%v", viewPath, resp.StatusCode, err)
		}
		rawView, _ := io.ReadAll(resp.Body)
		resp.Body.Close()
		for _, token := range []string{`"stack"`, `"row"`, `"metric"`, `"keyValue"`, `"actions"`} {
			if !strings.Contains(string(rawView), token) {
				t.Fatalf("%s missing schema node %s: %s", viewPath, token, string(rawView))
			}
		}
		if (viewPath == "/dsh-go/v1/views/byd.han.dmi/cockpit" || viewPath == "/dsh-go/v1/views/byd.han.dmi/trips") && !strings.Contains(string(rawView), `"progress"`) {
			t.Fatalf("%s missing progress node: %s", viewPath, string(rawView))
		}
	}

	// 4. invoke blocked while moving (HighRisk)
	b.SetSpeedKmh(30, "D")
	resp, err = http.Post(srv.URL+"/dsh-go/v1/invoke", "application/json", strings.NewReader(`{"tool":"byd_control_door_lock","args":{"action":"unlock"}}`))
	if err != nil {
		t.Fatalf("invoke failed: %v", err)
	}
	resp.Body.Close()
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 for HighRisk while moving, got %d", resp.StatusCode)
	}
	b.SetSpeedKmh(0, "P")

	// 5. prompt & sessions
	resp, err = http.Post(srv.URL+"/api/dsh/v1/prompt", "application/json", strings.NewReader(`{"prompt":"查一下电量"}`))
	if err != nil || resp.StatusCode != 200 {
		t.Fatalf("prompt failed: status=%v err=%v", resp.StatusCode, err)
	}
	var promptRes map[string]any
	_ = json.NewDecoder(resp.Body).Decode(&promptRes)
	resp.Body.Close()
	if promptRes["ok"] != true {
		t.Fatalf("expected ok=true, got %+v", promptRes)
	}

	resp, err = http.Get(srv.URL + "/api/dsh/v1/sessions")
	if err != nil || resp.StatusCode != 200 {
		t.Fatalf("sessions failed: %v", err)
	}
	var sessRes struct {
		Sessions []struct {
			MessageCount int `json:"message_count"`
		} `json:"sessions"`
	}
	_ = json.NewDecoder(resp.Body).Decode(&sessRes)
	resp.Body.Close()
	if len(sessRes.Sessions) != 1 || sessRes.Sessions[0].MessageCount < 2 {
		t.Fatalf("expected session with >=2 messages, got %+v", sessRes)
	}
}

func TestBearerAuthAndLoopbackHelper(t *testing.T) {
	if !IsLoopbackHost("127.0.0.1:18766") || !IsLoopbackHost("localhost:18766") || !IsLoopbackHost("[::1]:18766") {
		t.Fatalf("expected loopback addresses to return true")
	}
	if IsLoopbackHost("0.0.0.0:18766") || IsLoopbackHost("192.168.1.20:18766") {
		t.Fatalf("expected non-loopback addresses to return false")
	}

	b := New(Config{AuthToken: "secret-lan-token-12345"})
	srv := httptest.NewServer(b.Handler())
	defer srv.Close()

	resp, _ := http.Get(srv.URL + "/dsh-go/v1/capabilities")
	resp.Body.Close()
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 without bearer token, got %d", resp.StatusCode)
	}

	req, _ := http.NewRequest(http.MethodGet, srv.URL+"/dsh-go/v1/capabilities", nil)
	req.Header.Set("Authorization", "Bearer secret-lan-token-12345")
	resp, _ = http.DefaultClient.Do(req)
	resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 with valid bearer token, got %d", resp.StatusCode)
	}
}

func TestMCPHTTPAndStdio(t *testing.T) {
	b := New(Config{
		Trim: "121",
		SafetyGate: harness.NewSafetyGate(func(_ context.Context, _ harness.ApprovalRequest) (bool, error) {
			return false, nil
		}),
	})

	// Stdio MCP
	in := strings.Join([]string{
		`{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}`,
		`{"jsonrpc":"2.0","method":"notifications/initialized"}`,
		`{"jsonrpc":"2.0","id":2,"method":"tools/list"}`,
		`{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"byd_control_ac","arguments":{"temp_c":21}}}`,
		`{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"byd_control_door_lock","arguments":{"action":"unlock"}}}`,
		`{"jsonrpc":"2.0","id":5,"method":"unknown/method"}`,
	}, "\n") + "\n"

	var out bytes.Buffer
	if err := b.ServeMCPStdio(context.Background(), strings.NewReader(in), &out); err != nil {
		t.Fatalf("ServeMCPStdio: %v", err)
	}
	lines := strings.Split(strings.TrimSpace(out.String()), "\n")
	if len(lines) != 5 { // notification produces no response
		t.Fatalf("expected 5 JSON-RPC responses, got %d:\n%s", len(lines), out.String())
	}
	if !strings.Contains(lines[1], `"byd_query_vehicle_status"`) {
		t.Fatalf("tools/list missing expected tool: %s", lines[1])
	}
	if !strings.Contains(lines[2], `"isError":false`) {
		t.Fatalf("expected AC tool success: %s", lines[2])
	}
	if !strings.Contains(lines[3], `"isError":true`) {
		t.Fatalf("expected denied door lock isError=true: %s", lines[3])
	}
	if !strings.Contains(lines[4], `-32601`) {
		t.Fatalf("expected method not found -32601: %s", lines[4])
	}

	// HTTP MCP
	srv := httptest.NewServer(b.Handler())
	defer srv.Close()
	resp, err := http.Post(srv.URL+"/mcp", "application/json", strings.NewReader(`{"jsonrpc":"2.0","id":9,"method":"tools/list"}`))
	if err != nil || resp.StatusCode != 200 {
		t.Fatalf("HTTP /mcp failed: %v", err)
	}
	defer resp.Body.Close()
	var rpc struct {
		Result struct {
			Tools []any `json:"tools"`
		} `json:"result"`
	}
	_ = json.NewDecoder(resp.Body).Decode(&rpc)
	if len(rpc.Result.Tools) != 23 {
		t.Fatalf("expected 23 MCP tools, got %d", len(rpc.Result.Tools))
	}
}

func TestHanSpace2LayoutAndWhale(t *testing.T) {
	b := New(Config{Trim: "242"})

	// 1. List presets (6 incl. parked_lounge)
	listRes, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "list_presets"})
	if err != nil || listRes["ok"] != true {
		t.Fatalf("list_presets failed: res=%+v err=%v", listRes, err)
	}
	presets := listRes["data"].(map[string]any)["presets"].([]map[string]any)
	if len(presets) != 6 {
		t.Fatalf("expected 6 layout presets, got %d", len(presets))
	}

	// 2. Preset switching + compose patch + invalid fallback + 5-step undo cap
	for _, pid := range []string{"nav_focus", "pilot_companion", "music_theater", "ev_geek"} {
		res, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "preset", "preset_id": pid})
		if err != nil || res["ok"] != true {
			t.Fatalf("preset %s failed: %v", pid, err)
		}
	}
	compRes, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{
		"action":        "compose",
		"left_weight":   0.3,
		"center_weight": 0.4,
		"right_weight":  0.3,
		"accent_hex":    "#22D3EE",
		"glass_alpha":   0.8,
	})
	if err != nil || compRes["ok"] != true {
		t.Fatalf("compose patch failed: res=%+v err=%v", compRes, err)
	}
	cData := compRes["data"].(map[string]any)
	if cData["fallback_triggered"] != false || cData["undo_depth"].(int) != 5 {
		t.Fatalf("expected no fallback and undo_depth=5, got %+v", cData)
	}

	// Invalid widget triggers 3-column fallback
	badRes, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{
		"action": "compose",
		"layout": map[string]any{
			"columns": []map[string]any{
				{"weight": 1.0, "widgets": []map[string]any{{"type": "bogus_widget"}}},
			},
		},
	})
	if err != nil || badRes["ok"] != true {
		t.Fatalf("invalid compose should return fallback spec: res=%+v err=%v", badRes, err)
	}
	bData := badRes["data"].(map[string]any)
	if bData["fallback_triggered"] != true || bData["layout"].(CockpitLayoutSpec).PresetID != "default_three_col" {
		t.Fatalf("expected fallback to default_three_col, got %+v", bData)
	}

	// Invalid accent hex also falls back
	badAccent, _, _ := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{
		"action":     "compose",
		"accent_hex": "not-a-hex",
	})
	if badAccent["data"].(map[string]any)["fallback_triggered"] != true {
		t.Fatalf("expected fallback on invalid accent_hex, got %+v", badAccent)
	}

	// Undo restores previous valid layout (fallback layout pushed before badAccent)
	if undoRes, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "undo"}); err != nil || undoRes["ok"] != true {
		t.Fatalf("undo failed: res=%+v err=%v", undoRes, err)
	}
	// Undo depth capped at 5: drain remaining 4 undos, then next undo returns ok=false
	for i := 0; i < 4; i++ {
		if res, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "undo"}); err != nil || res["ok"] != true {
			t.Fatalf("undo #%d failed: res=%+v err=%v", i+2, res, err)
		}
	}
	if emptyUndo, _, _ := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "undo"}); emptyUndo["ok"] != false {
		t.Fatalf("expected undo stack empty after 5 undos, got %+v", emptyUndo)
	}

	// 3. Speed guards: compose blocked > 40 km/h, preset/reset/undo allowed at 80 km/h
	b.SetSpeedKmh(80, "D")
	if _, dec, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "compose", "accent_hex": "#112233"}); err == nil || dec.Allowed {
		t.Fatalf("expected compose blocked at 80 km/h, dec=%+v err=%v", dec, err)
	}
	if res, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "preset", "preset_id": "nav_focus"}); err != nil || res["ok"] != true {
		t.Fatalf("expected preset allowed at 80 km/h, res=%+v err=%v", res, err)
	}
	if res, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "reset"}); err != nil || res["ok"] != true {
		t.Fatalf("expected reset allowed at 80 km/h, res=%+v err=%v", res, err)
	}

	// 4. Whale persona & voice commands
	if res, _, err := b.ExecuteToolGated(context.Background(), "whale_persona_voice", map[string]any{"action": "set_persona", "enabled": false}); err != nil || res["data"].(WhaleState).PersonaEnabled {
		t.Fatalf("expected persona disabled, res=%+v err=%v", res, err)
	}
	if res, _, err := b.ExecuteToolGated(context.Background(), "whale_persona_voice", map[string]any{"action": "set_emotion", "emotion": "shy_tsundere"}); err != nil || res["data"].(WhaleState).Emotion != "shy_tsundere" {
		t.Fatalf("expected shy_tsundere emotion, res=%+v err=%v", res, err)
	}
	if res, _, err := b.ExecuteToolGated(context.Background(), "whale_persona_voice", map[string]any{"action": "voice_mode", "mode": "realtime_ws"}); err != nil || res["data"].(WhaleState).VoiceMode != "realtime_ws" {
		t.Fatalf("expected realtime_ws mode, res=%+v err=%v", res, err)
	}
	if res, _, err := b.ExecuteToolGated(context.Background(), "whale_persona_voice", map[string]any{"action": "stop_speech"}); err != nil || res["data"].(WhaleState).Speaking {
		t.Fatalf("expected speaking=false after stop_speech, res=%+v err=%v", res, err)
	}
}

func TestHanSpace21WakeWallpaperAndXiaoDi(t *testing.T) {
	approved := false
	gate := harness.NewSafetyGate(func(_ context.Context, _ harness.ApprovalRequest) (bool, error) {
		return approved, nil
	})
	b := New(Config{Trim: "242", SafetyGate: gate})

	// 1. parked_lounge preset uses spacer widget + live_ocean wallpaper + floating_cards
	pRes, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "preset", "preset_id": "parked_lounge"})
	if err != nil || pRes["ok"] != true {
		t.Fatalf("parked_lounge preset failed: res=%+v err=%v", pRes, err)
	}
	spec := pRes["data"].(map[string]any)["layout"].(CockpitLayoutSpec)
	if len(spec.Columns) != 3 || spec.Columns[1].Widgets[0].Type != "spacer" || spec.Theme.WallpaperMode != "live_ocean" || spec.Theme.FloatingCards == nil || !*spec.Theme.FloatingCards {
		t.Fatalf("unexpected parked_lounge spec: %+v", spec)
	}

	// 2. auto_adapt resolves parked_lounge when parked P, drivingPreset when moving D
	adaptRes, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "auto_adapt", "enabled": true})
	if err != nil || adaptRes["data"].(map[string]any)["resolved_layout"].(CockpitLayoutSpec).PresetID != "parked_lounge" {
		t.Fatalf("expected parked_lounge when parked, got res=%+v err=%v", adaptRes, err)
	}
	b.SetSpeedKmh(60, "D")
	adaptDrive, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "auto_adapt", "enabled": true})
	if err != nil || adaptDrive["data"].(map[string]any)["resolved_layout"].(CockpitLayoutSpec).PresetID != "default_three_col" {
		t.Fatalf("expected default_three_col while driving, got res=%+v err=%v", adaptDrive, err)
	}

	// 3. set_wallpaper allowlist (incl. mirage:own) and rejection of invalid mode
	for _, wm := range []string{"live_starlight", "live_rain_neon", "live_dawn", "video", "mirage:own"} {
		res, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "set_wallpaper", "wallpaper_mode": wm})
		if err != nil || res["data"].(map[string]any)["wallpaper_mode"] != wm {
			t.Fatalf("set_wallpaper %q failed: res=%+v err=%v", wm, res, err)
		}
	}
	if _, _, err := b.ExecuteToolGated(context.Background(), "cockpit_layout_compose", map[string]any{"action": "set_wallpaper", "wallpaper_mode": "javascript:alert(1)"}); err == nil {
		t.Fatalf("expected invalid wallpaper_mode rejected")
	}

	// 4. set_wake_word & get_wake_config
	wwRes, _, err := b.ExecuteToolGated(context.Background(), "whale_persona_voice", map[string]any{
		"action":                "set_wake_word",
		"wake_word":             "你好小鲸，大肥鱼，x",
		"wake_enabled":          true,
		"continuous_dialog_sec": 99,
		"nowake_quick":          false,
	})
	if err != nil {
		t.Fatalf("set_wake_word failed: %v", err)
	}
	ws := wwRes["data"].(WhaleState)
	if ws.WakeWord != "你好小鲸,大肥鱼" || ws.ContinuousDialogSec != 60 || ws.NoWakeQuick {
		t.Fatalf("unexpected wake config: %+v", ws)
	}
	getWW, _, err := b.ExecuteToolGated(context.Background(), "whale_persona_voice", map[string]any{"action": "get_wake_config"})
	if err != nil || getWW["data"].(WhaleState).WakeWord != "你好小鲸,大肥鱼" {
		t.Fatalf("get_wake_config mismatch: res=%+v err=%v", getWW, err)
	}

	// 5. byd_xiaodi_cabin_system safety & state parity
	b.SetSpeedKmh(20, "D")
	if _, dec, err := b.ExecuteToolGated(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": "mirror_fold"}); err == nil || dec.Allowed {
		t.Fatalf("expected mirror_fold blocked at 20 km/h, dec=%+v err=%v", dec, err)
	}
	if _, dec, err := b.ExecuteToolGated(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": "trunk_open"}); err == nil || dec.Allowed {
		t.Fatalf("expected trunk_open blocked at 20 km/h, dec=%+v err=%v", dec, err)
	}

	b.SetSpeedKmh(0, "P")
	if _, dec, err := b.ExecuteToolGated(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": "trunk_open"}); err == nil || dec.Allowed {
		t.Fatalf("expected trunk_open denied when unconfirmed, dec=%+v err=%v", dec, err)
	}
	approved = true
	if res, _, err := b.ExecuteToolGated(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": "trunk_open"}); err != nil || !b.State().TrunkOpen {
		t.Fatalf("expected trunk_open succeeded when parked & confirmed: res=%+v err=%v", res, err)
	}
	if res, _, err := b.ExecuteToolGated(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": "mirror_fold"}); err != nil || !b.State().MirrorsFolded {
		t.Fatalf("expected mirror_fold succeeded when parked: res=%+v err=%v", res, err)
	}
	if _, _, err := b.ExecuteToolGated(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": "ambient_light", "on": true, "color": "极光青", "brightness": 88}); err != nil {
		t.Fatalf("ambient_light failed: %v", err)
	}
	if b.State().AmbientLightColor != "极光青" || b.State().AmbientLightBrightness != 88 {
		t.Fatalf("unexpected ambient light state: %+v", b.State())
	}
	if res, _, err := b.ExecuteToolGated(context.Background(), "byd_xiaodi_cabin_system", map[string]any{"action": "dial_phone", "contact_name": "家"}); err != nil || res["data"].(map[string]any)["intent"] != "ACTION_DIAL" {
		t.Fatalf("expected ACTION_DIAL intent, res=%+v err=%v", res, err)
	}
}

func TestWave2LedgerSentryTelemetryAndSplit(t *testing.T) {
	b := New(Config{Trim: "242"})

	// 1. Trip energy ledger fields
	ledgerRes, _, err := b.ExecuteToolGated(context.Background(), "byd_trip_energy_ledger", map[string]any{"scope": "summary"})
	if err != nil || ledgerRes["ok"] != true {
		t.Fatalf("byd_trip_energy_ledger failed: res=%+v err=%v", ledgerRes, err)
	}
	lData := ledgerRes["data"].(map[string]any)
	for _, key := range []string{
		"bms_ev_range_km", "projected_ev_range_km", "range_realism_ratio",
		"rolling_kwh_per_100km", "recent_50km_kwh_per_100km", "lfp_calibration_due", "daily_7d",
	} {
		if _, ok := lData[key]; !ok {
			t.Fatalf("ledger missing key %q: %+v", key, lData)
		}
	}

	// 2. Sentry 12V guardian thresholds & auto-disarm cutoff
	if got := Evaluate12VGuardian(12.6, 70); got != "NORMAL" {
		t.Fatalf("expected NORMAL, got %s", got)
	}
	if got := Evaluate12VGuardian(12.1, 70); got != "LOW_WARN" {
		t.Fatalf("expected LOW_WARN at 12.1V, got %s", got)
	}
	if got := Evaluate12VGuardian(12.6, 18); got != "LOW_WARN" {
		t.Fatalf("expected LOW_WARN at SOC 18%%, got %s", got)
	}
	if got := Evaluate12VGuardian(11.7, 70); got != "CRITICAL_CUTOFF" {
		t.Fatalf("expected CRITICAL_CUTOFF at 11.7V, got %s", got)
	}
	if got := Evaluate12VGuardian(12.6, 14); got != "CRITICAL_CUTOFF" {
		t.Fatalf("expected CRITICAL_CUTOFF at SOC 14%%, got %s", got)
	}

	armRes, _, err := b.ExecuteToolGated(context.Background(), "byd_sentry_guardian", map[string]any{"action": "arm"})
	if err != nil || armRes["ok"] != true {
		t.Fatalf("expected sentry arm ok: res=%+v err=%v", armRes, err)
	}
	b.SetVoltage12V(11.6, 70)
	stRes, _, _ := b.ExecuteToolGated(context.Background(), "byd_sentry_guardian", map[string]any{"action": "status"})
	sData := stRes["data"].(map[string]any)
	if sData["armed"] != false || sData["auto_cutoff_triggered"] != true || sData["health"] != "CRITICAL_CUTOFF" {
		t.Fatalf("expected auto-disarm cutoff on 11.6V, got %+v", sData)
	}
	reArm, _, _ := b.ExecuteToolGated(context.Background(), "byd_sentry_guardian", map[string]any{"action": "arm"})
	if reArm["ok"] != false {
		t.Fatalf("expected re-arm refused during CRITICAL_CUTOFF, got %+v", reArm)
	}
	// Push must also be blocked while CRITICAL_CUTOFF
	pushBlocked, _, _ := b.ExecuteToolGated(context.Background(), "byd_telemetry_push", map[string]any{"action": "push", "target": "wecom"})
	if pushBlocked["ok"] != false {
		t.Fatalf("expected push blocked during CRITICAL_CUTOFF, got %+v", pushBlocked)
	}

	// Restore healthy 12V and check telemetry payloads + raw url rejection
	b.SetVoltage12V(13.1, 76)
	for _, target := range []string{"wecom", "dingtalk", "feishu", "home_assistant", "abrp"} {
		prev, _, err := b.ExecuteToolGated(context.Background(), "byd_telemetry_push", map[string]any{"action": "preview", "target": target, "note": "test"})
		if err != nil || prev["ok"] != true {
			t.Fatalf("telemetry preview %s failed: res=%+v err=%v", target, prev, err)
		}
		pData := prev["data"].(map[string]any)
		if pData["payload"] == nil {
			t.Fatalf("telemetry preview %s missing payload", target)
		}
	}
	if _, _, err := b.ExecuteToolGated(context.Background(), "byd_telemetry_push", map[string]any{"action": "push", "url": "http://169.254.169.254/"}); err == nil {
		t.Fatalf("expected raw url param rejected")
	}

	// Verify schema never exposes raw url parameter
	for _, spec := range b.ToolSpecs() {
		if spec.Name == "byd_telemetry_push" {
			props := spec.Parameters["properties"].(map[string]any)
			if _, hasURL := props["url"]; hasURL {
				t.Fatalf("byd_telemetry_push schema must NOT expose url parameter")
			}
		}
	}

	// 3. Split screen & interconnect apps
	det, _, err := b.ExecuteToolGated(context.Background(), "byd_split_interconnect", map[string]any{"action": "detect"})
	if err != nil || det["ok"] != true {
		t.Fatalf("detect failed: %v", err)
	}
	rawDet, _ := json.Marshal(det)
	for _, pkg := range []string{"com.shihab.diplay", "com.andrerinas.headunitrevived", "com.huawei.hicar", "com.baidu.carlifevehicle", "com.carlink.car"} {
		if !strings.Contains(string(rawDet), pkg) {
			t.Fatalf("detect output missing verified package %s: %s", pkg, string(rawDet))
		}
	}
	b.SetSpeedKmh(45, "D")
	if _, dec, err := b.ExecuteToolGated(context.Background(), "byd_split_interconnect", map[string]any{"action": "split_screen"}); err == nil || dec.Allowed {
		t.Fatalf("expected split_screen blocked at 45 km/h, dec=%+v err=%v", dec, err)
	}
	b.SetSpeedKmh(20, "D")
	if splitRes, _, err := b.ExecuteToolGated(context.Background(), "byd_split_interconnect", map[string]any{"action": "split_screen"}); err != nil || splitRes["ok"] != true {
		t.Fatalf("expected split_screen allowed at 20 km/h: res=%+v err=%v", splitRes, err)
	}
}

func TestAndroidBridgeProxyMode(t *testing.T) {
	mockAndroid := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/mcp" {
			t.Errorf("expected /mcp proxy path, got %s", r.URL.Path)
		}
		if r.Header.Get("Authorization") != "Bearer android-secret-99999" {
			w.WriteHeader(http.StatusUnauthorized)
			_, _ = w.Write([]byte("bad token android-secret-99999"))
			return
		}
		var req struct {
			Params struct {
				Name string `json:"name"`
			} `json:"params"`
		}
		_ = json.NewDecoder(r.Body).Decode(&req)
		if req.Params.Name == "byd_query_vehicle_status" {
			writeJSON(w, http.StatusOK, map[string]any{
				"jsonrpc": "2.0",
				"id":      1,
				"result": map[string]any{
					"content": []map[string]any{{"type": "text", "text": `{"ok":true,"data":{"speed_kmh":72,"gear":"D"}}`}},
					"isError": false,
				},
			})
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"jsonrpc": "2.0",
			"id":      2,
			"result": map[string]any{
				"content": []map[string]any{{"type": "text", "text": `{"ok":true,"summary":"proxied"}`}},
				"isError": false,
			},
		})
	}))
	defer mockAndroid.Close()

	b := New(Config{
		AndroidBridgeURL: mockAndroid.URL,
		BridgeToken:      "android-secret-99999",
	})
	if b.Mode() != "android-proxy" {
		t.Fatalf("expected android-proxy mode")
	}
	vctx := b.VehicleContext()
	if vctx.SpeedKmh != 72 || vctx.Gear != "D" {
		t.Fatalf("expected proxied speed=72 gear=D, got %+v", vctx)
	}
	res, err := b.ExecuteTool(context.Background(), "byd_control_ac", map[string]any{"temp_c": 22})
	if err != nil || res["summary"] != "proxied" {
		t.Fatalf("expected proxied result, got res=%+v err=%v", res, err)
	}

	// Unreachable bridge must fail closed (never fall back to simulated 0 km/h, P).
	alwaysApprove := harness.NewSafetyGate(func(_ context.Context, _ harness.ApprovalRequest) (bool, error) {
		return true, nil
	})
	deadBridge := New(Config{
		AndroidBridgeURL: mockAndroid.URL,
		BridgeToken:      "android-secret-99999",
		SafetyGate:       alwaysApprove,
	})
	mockAndroid.Close()
	deadVctx := deadBridge.VehicleContext()
	if !math.IsNaN(deadVctx.SpeedKmh) || deadVctx.Gear != "UNKNOWN" || deadVctx.IgnitionOn {
		t.Fatalf("expected fail-closed unknown VehicleContext on unreachable bridge, got %+v", deadVctx)
	}
	if _, dec, err := deadBridge.ExecuteToolGated(context.Background(), "byd_control_door_lock", map[string]any{"action": "unlock"}); err == nil || dec.Allowed {
		t.Fatalf("expected HighRisk door lock rejected when bridge unreachable, dec=%+v err=%v", dec, err)
	}

	// Bridge response omitting speed_kmh must also fail closed.
	incompleteAndroid := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		writeJSON(w, http.StatusOK, map[string]any{
			"jsonrpc": "2.0",
			"id":      1,
			"result": map[string]any{
				"content": []map[string]any{{"type": "text", "text": `{"ok":true,"data":{"gear":"P"}}`}},
				"isError": false,
			},
		})
	}))
	defer incompleteAndroid.Close()
	incompleteBridge := New(Config{
		AndroidBridgeURL: incompleteAndroid.URL,
		SafetyGate:       alwaysApprove,
	})
	incVctx := incompleteBridge.VehicleContext()
	if !math.IsNaN(incVctx.SpeedKmh) || incVctx.Gear != "UNKNOWN" {
		t.Fatalf("expected fail-closed unknown VehicleContext when speed_kmh omitted, got %+v", incVctx)
	}
	if _, dec, err := incompleteBridge.ExecuteToolGated(context.Background(), "byd_control_door_lock", map[string]any{"action": "unlock"}); err == nil || dec.Allowed {
		t.Fatalf("expected HighRisk door lock rejected when speed_kmh omitted, dec=%+v err=%v", dec, err)
	}
}

func TestWave9MemoryAndProactiveContract(t *testing.T) {
	b := New(Config{
		Trim:      "242",
		AuthToken: "wave9-secret-token-888888",
	})
	srv := httptest.NewServer(b.Handler())
	defer srv.Close()

	doReq := func(method, path, body, token string) (*http.Response, map[string]any) {
		t.Helper()
		var rdr io.Reader
		if body != "" {
			rdr = strings.NewReader(body)
		}
		req, err := http.NewRequest(method, srv.URL+path, rdr)
		if err != nil {
			t.Fatalf("NewRequest: %v", err)
		}
		req.Header.Set("Content-Type", "application/json")
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatalf("Do %s %s: %v", method, path, err)
		}
		defer resp.Body.Close()
		var out map[string]any
		_ = json.NewDecoder(resp.Body).Decode(&out)
		return resp, out
	}

	// 1. All Wave 9 endpoints require Bearer auth when AuthToken is configured.
	for _, ep := range []string{
		"/api/dsh/v1/memory/recall",
		"/api/dsh/v1/memory/capture",
		"/api/dsh/v1/proactive/evaluate",
		"/api/dsh/v1/proactive/feedback",
	} {
		resp, _ := doReq(http.MethodPost, ep, `{}`, "")
		if resp.StatusCode != http.StatusUnauthorized {
			t.Fatalf("expected 401 without Bearer on %s, got %d", ep, resp.StatusCode)
		}
	}

	tok := "wave9-secret-token-888888"

	// 2. Capture explicit memory (Android nested payload format) and scrub embedded secret.
	resp, capOut := doReq(http.MethodPost, "/api/dsh/v1/memory/capture",
		`{"source":"byd-han-dmi","channel":"explicit","memory":{"id":"m1","type":"preference","text":"主人空调喜欢 23 度，令牌 sk-1234567890abcdefghij"}}`, tok)
	if resp.StatusCode != http.StatusOK || capOut["ok"] != true {
		t.Fatalf("memory capture failed: status=%d out=%+v", resp.StatusCode, capOut)
	}

	// 3. Recall by keyword must match, emit both summary & profile_summary, and NEVER leak plaintext API key.
	resp, recOut := doReq(http.MethodPost, "/api/dsh/v1/memory/recall",
		`{"query":"空调","max_bytes":1200}`, tok)
	if resp.StatusCode != http.StatusOK || recOut["ok"] != true {
		t.Fatalf("memory recall failed: status=%d out=%+v", resp.StatusCode, recOut)
	}
	summary, _ := recOut["summary"].(string)
	profileSummary, _ := recOut["profile_summary"].(string)
	if !strings.Contains(summary, "23 度") || profileSummary != summary {
		t.Fatalf("expected recalled summary & profile_summary to include 23 度, got summary=%q profile=%q", summary, profileSummary)
	}
	if strings.Contains(summary, "sk-1234567890abcdefghij") {
		t.Fatalf("memory recall leaked un-scrubbed secret: %q", summary)
	}

	// 3b. Raw chat turn capture must NOT pollute durable memories (P1-7).
	resp, rawCap := doReq(http.MethodPost, "/api/dsh/v1/memory/capture",
		`{"source":"byd-han-dmi","channel":"realtime","user_text":"今天天气真好","assistant_text":"是的呢主人"}`, tok)
	if resp.StatusCode != http.StatusOK || rawCap["ok"] != true || rawCap["durable"] != false {
		t.Fatalf("expected raw turn capture durable=false, got status=%d out=%+v", resp.StatusCode, rawCap)
	}
	if int(rawCap["total"].(float64)) != 1 {
		t.Fatalf("raw turn capture must not increment durable memory count, got %+v", rawCap)
	}

	// 4. Proactive evaluate: low_energy (vehicle_context), gear_transition (departure & arrival), api_balance_low, cabin_boot.
	resp, evLow := doReq(http.MethodPost, "/api/dsh/v1/proactive/evaluate",
		`{"event_type":"low_energy","vehicle_context":{"soc_pct":14,"gear":"D"},"car_bridge_url":"http://127.0.0.1:8787"}`, tok)
	if resp.StatusCode != http.StatusOK || evLow["ok"] != true {
		t.Fatalf("proactive low_energy failed: %d %+v", resp.StatusCode, evLow)
	}
	sugs, _ := evLow["suggestions"].([]any)
	if len(sugs) != 1 {
		t.Fatalf("expected 1 low_energy suggestion, got %+v", evLow)
	}
	sug0 := sugs[0].(map[string]any)
	if sug0["category"] != "low_energy" || sug0["priority"] != "high" {
		t.Fatalf("unexpected low_energy suggestion: %+v", sug0)
	}

	resp, evDep := doReq(http.MethodPost, "/api/dsh/v1/proactive/evaluate",
		`{"event_type":"gear_transition","extra":{"transition":"departure"}}`, tok)
	if resp.StatusCode != http.StatusOK || len(evDep["suggestions"].([]any)) != 1 {
		t.Fatalf("expected departure suggestion, got %+v", evDep)
	}

	resp, evArr := doReq(http.MethodPost, "/api/dsh/v1/proactive/evaluate",
		`{"event_type":"gear_transition","extra":{"transition":"arrival"}}`, tok)
	if resp.StatusCode != http.StatusOK || len(evArr["suggestions"].([]any)) != 1 {
		t.Fatalf("expected arrival suggestion, got %+v", evArr)
	}
	arrAct := evArr["suggestions"].([]any)[0].(map[string]any)["action"].(map[string]any)
	if arrAct["tool"] != "byd_sentry_guardian" {
		t.Fatalf("expected arrival action tool byd_sentry_guardian, got %+v", arrAct)
	}

	resp, evBoot := doReq(http.MethodPost, "/api/dsh/v1/proactive/evaluate",
		`{"event_type":"cabin_boot"}`, tok)
	if resp.StatusCode != http.StatusOK || len(evBoot["suggestions"].([]any)) != 1 {
		t.Fatalf("expected cabin_boot suggestion when memories > 0, got %+v", evBoot)
	}

	// 5. Proactive feedback validation & persistence.
	resp, _ = doReq(http.MethodPost, "/api/dsh/v1/proactive/feedback", `{"outcome":"accepted"}`, tok)
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected 400 when suggestion_id missing, got %d", resp.StatusCode)
	}
	resp, fbOut := doReq(http.MethodPost, "/api/dsh/v1/proactive/feedback",
		`{"suggestion_id":"pa_1","outcome":"accepted","source":"byd-han-dmi"}`, tok)
	if resp.StatusCode != http.StatusOK || fbOut["ok"] != true {
		t.Fatalf("proactive feedback failed: %d %+v", resp.StatusCode, fbOut)
	}

	// 6. Forget memory by keyword.
	resp, fgtOut := doReq(http.MethodPost, "/api/dsh/v1/memory/capture",
		`{"action":"forget","keyword":"23 度"}`, tok)
	if resp.StatusCode != http.StatusOK || int(fgtOut["removed"].(float64)) != 1 {
		t.Fatalf("expected 1 memory forgotten, got %d %+v", resp.StatusCode, fgtOut)
	}
}
