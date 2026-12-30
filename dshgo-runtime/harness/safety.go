package harness

import (
	"context"
	"fmt"
	"maps"
	"math"
	"strings"
	"sync"
	"time"
)

// RiskTier classifies automotive tool actions for runtime safety gating.
type RiskTier int

const (
	SafeRead RiskTier = iota
	CabinActuation
	HighRisk
)

// String returns the human-readable tier name.
func (t RiskTier) String() string {
	switch t {
	case SafeRead:
		return "safe_read"
	case CabinActuation:
		return "cabin_actuation"
	case HighRisk:
		return "high_risk"
	default:
		return "high_risk"
	}
}

// VehicleContext captures the real-time driving state evaluated by SafetyGate.
type VehicleContext struct {
	SpeedKmh   float64 `json:"speed_kmh"`
	Gear       string  `json:"gear"`
	IgnitionOn bool    `json:"ignition_on"`
}

// ApprovalRequest describes a HighRisk action awaiting explicit driver approval.
type ApprovalRequest struct {
	ToolName  string         `json:"tool_name"`
	Tier      RiskTier       `json:"tier"`
	Args      map[string]any `json:"args"`
	Reason    string         `json:"reason"`
	SpeedKmh  float64        `json:"speed_kmh"`
	Gear      string         `json:"gear"`
	ExpiresAt time.Time      `json:"expires_at"`
}

// ApprovalFunc prompts the user/UI to approve or deny a HighRisk tool call when parked.
type ApprovalFunc func(ctx context.Context, req ApprovalRequest) (bool, error)

// SafetyDecision is the outcome of evaluating a tool call through SafetyGate.
type SafetyDecision struct {
	Allowed          bool           `json:"allowed"`
	Tier             RiskTier       `json:"tier"`
	EffectiveArgs    map[string]any `json:"effective_args"`
	Downgraded       bool           `json:"downgraded,omitempty"`
	Warning          string         `json:"warning,omitempty"`
	Reason           string         `json:"reason,omitempty"`
	RequiresApproval bool           `json:"requires_approval,omitempty"`
	Approved         bool           `json:"approved,omitempty"`
}

const (
	DefaultHighRiskSpeedLimitKmh      = 1.0
	DefaultTrunkSpeedLimitKmh         = 3.0
	DefaultMirrorFoldSpeedLimitKmh    = 10.0
	DefaultVentilateSpeedLimitKmh     = 60.0
	DefaultSplitScreenSpeedLimitKmh   = 30.0
	DefaultLayoutComposeSpeedLimitKmh = 40.0
	DefaultApprovalTimeout            = 60 * time.Second
)

var defaultToolTiers = map[string]RiskTier{
	"byd_query_vehicle_status":     SafeRead,
	"obd_diagnose_health":          SafeRead,
	"dmi_energy_advisor":           SafeRead,
	"dmi_maintenance_manager":      SafeRead,
	"china_weather_air":            SafeRead,
	"byd_trip_energy_ledger":       SafeRead,
	"byd_sentry_guardian":          SafeRead,
	"byd_telemetry_push":           SafeRead,
	"byd_split_interconnect":       SafeRead,
	"cockpit_layout_compose":       SafeRead,
	"whale_persona_voice":          SafeRead,
	"byd_xiaodi_cabin_system":      CabinActuation,
	"byd_control_ac":               CabinActuation,
	"byd_control_seat_comfort":     CabinActuation,
	"byd_control_windows_sunroof":  CabinActuation,
	"byd_control_air_purifier":     CabinActuation,
	"byd_control_driving_features": CabinActuation,
	"china_navigate":               CabinActuation,
	"china_play_music":             CabinActuation,
	"car_media_control":            CabinActuation,
	"car_launch_app":               CabinActuation,
	"dshgo_scene_macro":            CabinActuation,
	"byd_control_door_lock":        HighRisk,
	"obd_clear_dtc":                HighRisk,
}

// SafetyGate enforces the 3-tier automotive safety policy across tool invocations.
type SafetyGate struct {
	mu                    sync.RWMutex
	highRiskSpeedLimitKmh float64
	ventilateSpeedLimit   float64
	approvalTimeout       time.Duration
	approvalFn            ApprovalFunc
	tiers                 map[string]RiskTier
}

// NewSafetyGate creates a SafetyGate with BYD Han DM-i safety defaults.
func NewSafetyGate(approvalFn ApprovalFunc) *SafetyGate {
	tiers := make(map[string]RiskTier, len(defaultToolTiers))
	maps.Copy(tiers, defaultToolTiers)
	return &SafetyGate{
		highRiskSpeedLimitKmh: DefaultHighRiskSpeedLimitKmh,
		ventilateSpeedLimit:   DefaultVentilateSpeedLimitKmh,
		approvalTimeout:       DefaultApprovalTimeout,
		approvalFn:            approvalFn,
		tiers:                 tiers,
	}
}

// SetApprovalFunc updates the approval callback (e.g., when a UI attaches).
func (g *SafetyGate) SetApprovalFunc(fn ApprovalFunc) {
	g.mu.Lock()
	defer g.mu.Unlock()
	g.approvalFn = fn
}

// SetApprovalTimeout overrides the approval timeout (values <= 0 reset to 60s).
func (g *SafetyGate) SetApprovalTimeout(d time.Duration) {
	g.mu.Lock()
	defer g.mu.Unlock()
	if d <= 0 {
		g.approvalTimeout = DefaultApprovalTimeout
		return
	}
	g.approvalTimeout = d
}

// SetTier registers or overrides the risk tier for a tool name.
func (g *SafetyGate) SetTier(toolName string, tier RiskTier) {
	g.mu.Lock()
	defer g.mu.Unlock()
	g.tiers[toolName] = tier
}

// TierOf returns the risk tier for toolName. Unknown tools fail closed as HighRisk.
func (g *SafetyGate) TierOf(toolName string) RiskTier {
	g.mu.RLock()
	defer g.mu.RUnlock()
	if tier, ok := g.tiers[toolName]; ok {
		return tier
	}
	return HighRisk
}

// Evaluate applies speed interlocks, cabin downgrades, and HighRisk approval gating.
func (g *SafetyGate) Evaluate(ctx context.Context, toolName string, args map[string]any, vctx VehicleContext) SafetyDecision {
	tier := g.TierOf(toolName)
	eff := copyMap(args)
	action := strings.ToLower(strings.TrimSpace(asString(eff["action"])))

	// Reclassify action-dependent tools so mutating sub-actions cannot bypass gating.
	switch toolName {
	case "obd_diagnose_health":
		if action == "clear_dtc" {
			tier = HighRisk
		}
	case "byd_sentry_guardian":
		switch action {
		case "", "status", "events":
			tier = SafeRead
		default: // arm, disarm, or unknown action
			tier = CabinActuation
		}
	case "byd_telemetry_push":
		switch action {
		case "", "preview":
			tier = SafeRead
		default: // push or unknown action
			tier = CabinActuation
		}
	case "byd_split_interconnect":
		switch action {
		case "", "detect":
			tier = SafeRead
		default: // interconnect, split_screen, or unknown action
			tier = CabinActuation
		}
	case "cockpit_layout_compose":
		switch action {
		case "", "get", "list_presets":
			tier = SafeRead
		default: // preset, compose, undo, reset, auto_adapt, set_wallpaper, or unknown action
			tier = CabinActuation
		}
	case "whale_persona_voice":
		switch action {
		case "", "status", "get_wake_config":
			tier = SafeRead
		default: // set_persona, set_emotion, voice_mode, stop_speech, set_wake_word, or unknown action
			tier = CabinActuation
		}
	case "byd_xiaodi_cabin_system":
		switch action {
		case "trunk_open", "trunk_close":
			tier = HighRisk
		case "mirror_fold", "mirror_unfold",
			"ambient_light", "cabin_light",
			"screen_brightness", "screen_rotate", "screen_off", "screen_on",
			"dashcam_photo", "dashcam_lock", "open_radio", "dial_phone",
			"set_volume", "go_home", "handoff_xiaodi":
			tier = CabinActuation
		default: // unknown action fails closed as HighRisk
			tier = HighRisk
		}
	}

	decision := SafetyDecision{
		Allowed:       true,
		Tier:          tier,
		EffectiveArgs: eff,
	}

	speedUnknown := math.IsNaN(vctx.SpeedKmh) || math.IsInf(vctx.SpeedKmh, 0) || vctx.SpeedKmh < 0

	switch tier {
	case SafeRead:
		return decision

	case CabinActuation:
		if toolName == "byd_control_windows_sunroof" && (speedUnknown || vctx.SpeedKmh > g.ventilateSpeedLimit) {
			downgradeWindowsForSpeed(&decision, vctx.SpeedKmh)
		}
		if toolName == "byd_split_interconnect" && action == "split_screen" {
			if speedUnknown {
				decision.Allowed = false
				decision.Reason = "车速未知，禁止重新编排分屏应用，请确认车机连接正常并在停车或低速时操作"
				return decision
			}
			if vctx.SpeedKmh > DefaultSplitScreenSpeedLimitKmh {
				decision.Allowed = false
				decision.Reason = "车速超过 30 km/h 时禁止重新编排分屏应用，请停车或低速时操作"
				return decision
			}
		}
		if toolName == "cockpit_layout_compose" && action == "compose" {
			if speedUnknown {
				decision.Allowed = false
				decision.Reason = "车速未知，禁止自由编排座舱布局（fail-closed）；预设切换/撤销/恢复默认三栏不受限制"
				return decision
			}
			if vctx.SpeedKmh > DefaultLayoutComposeSpeedLimitKmh {
				decision.Allowed = false
				decision.Reason = "车速超过 40 km/h 时禁止自由编排座舱布局，请使用预设切换、撤销或恢复默认三栏"
				return decision
			}
		}
		if toolName == "byd_xiaodi_cabin_system" && (action == "mirror_fold" || action == "mirror_unfold") {
			if speedUnknown {
				decision.Allowed = false
				decision.Reason = "车速未知，禁止折叠或展开外后视镜（fail-closed），请停车或确认车速 ≤10 km/h 后操作"
				return decision
			}
			if vctx.SpeedKmh > DefaultMirrorFoldSpeedLimitKmh {
				decision.Allowed = false
				decision.Reason = fmt.Sprintf("车速超过 10 km/h（当前 %.1f km/h）时禁止折叠/展开外后视镜，请停车或低速时操作", vctx.SpeedKmh)
				return decision
			}
		}
		return decision

	case HighRisk:
		g.mu.RLock()
		limit := g.highRiskSpeedLimitKmh
		timeout := g.approvalTimeout
		approvalFn := g.approvalFn
		g.mu.RUnlock()

		// Trunk open/close parity with Android DshGoSafetyGate: parked P / <= 3.0 km/h + explicit confirm.
		if toolName == "byd_xiaodi_cabin_system" && (action == "trunk_open" || action == "trunk_close") {
			limit = DefaultTrunkSpeedLimitKmh
		}

		if speedUnknown {
			decision.Allowed = false
			decision.Reason = fmt.Sprintf("高风险操作 %s 已拒绝：无法获取有效车速（fail-closed），请确认车机连接正常并在驻车状态下重试", toolName)
			return decision
		}
		if vctx.SpeedKmh > limit {
			decision.Allowed = false
			decision.Reason = fmt.Sprintf("高风险操作 %s 已拒绝：当前车速 %.1f km/h > %.1f km/h，请在驻车状态（P挡/车速≤%.1f km/h）下执行", toolName, vctx.SpeedKmh, limit, limit)
			return decision
		}

		decision.RequiresApproval = true
		if approvalFn == nil {
			// Fail closed when no explicit approval handler is wired.
			decision.Allowed = false
			decision.Reason = fmt.Sprintf("高风险操作 %s 需要驾驶员明确确认，但当前未配置审批回调（fail-closed）", toolName)
			return decision
		}

		req := ApprovalRequest{
			ToolName:  toolName,
			Tier:      tier,
			Args:      copyMap(eff),
			Reason:    fmt.Sprintf("即将执行高风险车控指令 %s（当前车速 %.1f km/h，挡位 %s），是否确认执行？", toolName, vctx.SpeedKmh, vctx.Gear),
			SpeedKmh:  vctx.SpeedKmh,
			Gear:      vctx.Gear,
			ExpiresAt: time.Now().UTC().Add(timeout),
		}

		approvalCtx, cancel := context.WithTimeout(ctx, timeout)
		defer cancel()

		approved, err := approvalFn(approvalCtx, req)
		if err != nil {
			decision.Allowed = false
			if approvalCtx.Err() == context.DeadlineExceeded {
				decision.Reason = fmt.Sprintf("高风险操作 %s 审批超时（%s），已自动取消", toolName, timeout)
			} else if approvalCtx.Err() == context.Canceled {
				decision.Reason = fmt.Sprintf("高风险操作 %s 审批已取消", toolName)
			} else {
				decision.Reason = fmt.Sprintf("高风险操作 %s 审批失败（fail-closed）：%v", toolName, err)
			}
			return decision
		}
		if !approved {
			decision.Allowed = false
			decision.Reason = fmt.Sprintf("驾驶员已拒绝高风险操作 %s", toolName)
			return decision
		}
		decision.Approved = true
		return decision

	default:
		decision.Allowed = false
		decision.Reason = fmt.Sprintf("未知安全等级，已拒绝执行 %s", toolName)
		return decision
	}
}

func downgradeWindowsForSpeed(d *SafetyDecision, speedKmh float64) {
	args := d.EffectiveArgs
	action := strings.ToLower(strings.TrimSpace(asString(args["action"])))
	winPct, hasWinPct := asFloat(args["window_pct"])
	if !hasWinPct {
		winPct, hasWinPct = asFloat(args["percent"])
	}
	roofPct, hasRoofPct := asFloat(args["sunroof_pct"])

	needsDowngrade := action == "open" || action == "open_all" || action == "full_open" ||
		(hasWinPct && winPct > 20) || (hasRoofPct && roofPct > 25)
	if !needsDowngrade {
		return
	}

	args["action"] = "ventilate"
	if hasWinPct && winPct > 20 {
		if _, ok := args["window_pct"]; ok {
			args["window_pct"] = 15.0
		}
		if _, ok := args["percent"]; ok {
			args["percent"] = 15.0
		}
	} else if action == "open" || action == "open_all" || action == "full_open" {
		args["window_pct"] = 15.0
	}
	if hasRoofPct && roofPct > 25 {
		args["sunroof_pct"] = 15.0
	} else if _, hasTarget := args["target"]; hasTarget {
		target := strings.ToLower(strings.TrimSpace(asString(args["target"])))
		if target == "sunroof" || target == "all" {
			args["sunroof_pct"] = 15.0
		}
	}

	d.Downgraded = true
	if math.IsNaN(speedKmh) || math.IsInf(speedKmh, 0) || speedKmh < 0 {
		d.Warning = "当前车速未知，为保证行车安全，已将全开车窗/天窗自动降级为微开透气（15%）"
	} else {
		d.Warning = fmt.Sprintf("当前车速 %.1f km/h（>60 km/h），为降低风噪与保证行车安全，已将全开车窗/天窗自动降级为微开透气（15%%）", speedKmh)
	}
}

func copyMap(m map[string]any) map[string]any {
	if m == nil {
		return map[string]any{}
	}
	cp := make(map[string]any, len(m))
	for k, v := range m {
		if nested, ok := v.(map[string]any); ok {
			cp[k] = copyMap(nested)
		} else {
			cp[k] = v
		}
	}
	return cp
}

func asString(v any) string {
	if s, ok := v.(string); ok {
		return s
	}
	return ""
}

func asFloat(v any) (float64, bool) {
	switch n := v.(type) {
	case float64:
		return n, true
	case float32:
		return float64(n), true
	case int:
		return float64(n), true
	case int64:
		return float64(n), true
	case int32:
		return float64(n), true
	default:
		return 0, false
	}
}
