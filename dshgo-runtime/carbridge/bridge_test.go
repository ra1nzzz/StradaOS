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
	if got := len(b.ToolSpecs()); got != 20 {
		t.Fatalf("expected exactly 20 tools, got %d", got)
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
	if int(caps["toolsCount"].(float64)) != 20 {
		t.Fatalf("expected toolsCount 20, got %v", caps["toolsCount"])
	}
	if caps["version"] != "1.1.0" {
		t.Fatalf("expected version 1.1.0, got %v", caps["version"])
	}

	// 2. contributions (3 views)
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
	if len(contrib.Views) != 3 {
		t.Fatalf("expected 3 contribution views, got %+v", contrib.Views)
	}

	// 3. cockpit, trips, and sentry view schemas
	for _, viewPath := range []string{
		"/dsh-go/v1/views/byd.han.dmi/cockpit",
		"/dsh-go/v1/views/byd.han.dmi/trips",
		"/dsh-go/v1/views/byd.han.dmi/sentry",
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
		if viewPath != "/dsh-go/v1/views/byd.han.dmi/sentry" && !strings.Contains(string(rawView), `"progress"`) {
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
	if len(rpc.Result.Tools) != 20 {
		t.Fatalf("expected 20 MCP tools, got %d", len(rpc.Result.Tools))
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
