package carbridge

import (
	"bufio"
	"bytes"
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"net"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"

	"github.com/ra1nzzz/StradaOS/dshgo-runtime/harness"
)

// TrimSpec captures factory specifications for a 2022 BYD Han DM-i China Edition trim.
type TrimSpec struct {
	Trim             string  `json:"trim"`
	Label            string  `json:"label"`
	BatteryKWh       float64 `json:"battery_kwh"`
	MotorCode        string  `json:"motor_code"`
	MotorPowerKW     int     `json:"motor_power_kw"`
	MotorTorqueNm    int     `json:"motor_torque_nm"`
	EngineCode       string  `json:"engine_code"`
	EngineDesc       string  `json:"engine_desc"`
	NEDCEVRangeKm    int     `json:"nedc_ev_range_km"`
	WLTCEVRangeKm    int     `json:"wltc_ev_range_km"`
	FuelLPer100Km    float64 `json:"fuel_l_per_100km"`
	TankLiters       int     `json:"tank_liters"`
	DCFastChargeKW   int     `json:"dc_fast_charge_kw"`
	VTOLPowerKW      float64 `json:"vtol_power_kw"`
	TyreSpec         string  `json:"tyre_spec"`
	TyreTargetKPa    int     `json:"tyre_target_kpa"`
	TyreLowWarnKPa   int     `json:"tyre_low_warn_kpa"`
	TyreHighWarnKPa  int     `json:"tyre_high_warn_kpa"`
}

// TrimSpecs defines the verified 2022 BYD Han DM-i 121KM and 242KM specifications.
var TrimSpecs = map[string]TrimSpec{
	"121": {
		Trim:            "121",
		Label:           "2022 比亚迪汉 DM-i 121KM",
		BatteryKWh:      18.3,
		MotorCode:       "EHS145",
		MotorPowerKW:    145,
		MotorTorqueNm:   316,
		EngineCode:      "BYD476ZQC",
		EngineDesc:      "1.5Ti (102kW / 231N·m)",
		NEDCEVRangeKm:   121,
		WLTCEVRangeKm:   101,
		FuelLPer100Km:   4.2,
		TankLiters:      50,
		DCFastChargeKW:  40,
		VTOLPowerKW:     3.3,
		TyreSpec:        "245/45 R19",
		TyreTargetKPa:   250,
		TyreLowWarnKPa:  210,
		TyreHighWarnKPa: 290,
	},
	"242": {
		Trim:            "242",
		Label:           "2022 比亚迪汉 DM-i 242KM 旗舰型",
		BatteryKWh:      37.5,
		MotorCode:       "EHS160",
		MotorPowerKW:    160,
		MotorTorqueNm:   325,
		EngineCode:      "BYD476ZQC",
		EngineDesc:      "1.5Ti (102kW / 231N·m)",
		NEDCEVRangeKm:   242,
		WLTCEVRangeKm:   202,
		FuelLPer100Km:   4.5,
		TankLiters:      50,
		DCFastChargeKW:  80,
		VTOLPowerKW:     6.0,
		TyreSpec:        "245/45 R19",
		TyreTargetKPa:   250,
		TyreLowWarnKPa:  210,
		TyreHighWarnKPa: 290,
	},
}

// TyrePressures stores 245/45 R19 tyre pressures in kPa (target 250 kPa).
type TyrePressures struct {
	FL int `json:"fl_kpa"`
	FR int `json:"fr_kpa"`
	RL int `json:"rl_kpa"`
	RR int `json:"rr_kpa"`
}

// WindowState stores window, sunroof, and sunshade opening percentages (0-100).
type WindowState struct {
	FL       int `json:"fl_pct"`
	FR       int `json:"fr_pct"`
	RL       int `json:"rl_pct"`
	RR       int `json:"rr_pct"`
	Sunroof  int `json:"sunroof_pct"`
	Sunshade int `json:"sunshade_pct"`
}

// ACState stores dual-zone climate control state (17-32°C, wind 1-7).
type ACState struct {
	Power          bool   `json:"power"`
	DriverTempC    int    `json:"driver_temp_c"`
	PassengerTempC int    `json:"passenger_temp_c"`
	WindLevel      int    `json:"wind_level"`
	CycleMode      string `json:"cycle_mode"` // internal | external
	FrontDefrost   bool   `json:"front_defrost"`
	RearDefrost    bool   `json:"rear_defrost"`
}

// SeatState stores front seat ventilation/heating (0=off,1=low,2=high) and steering wheel heat.
type SeatState struct {
	DriverVent    int  `json:"driver_vent"`
	DriverHeat    int  `json:"driver_heat"`
	PassengerVent int  `json:"passenger_vent"`
	PassengerHeat int  `json:"passenger_heat"`
	SteeringHeat  bool `json:"steering_heat"`
}

// AirQualityState stores GreenClean PM2.5 and anion purifier readings.
type AirQualityState struct {
	PM25Inside  int  `json:"pm25_inside"`
	PM25Outside int  `json:"pm25_outside"`
	PurifierOn  bool `json:"purifier_on"`
	AnionOn     bool `json:"anion_on"`
}

// VehicleState represents the simulated 2022 BYD Han DM-i state.
type VehicleState struct {
	Trim           string          `json:"trim"`
	SOCPct         int             `json:"soc_pct"`
	SOCTargetPct   int             `json:"soc_target_pct"`
	EVRangeKm      int             `json:"ev_range_km"`
	FuelRangeKm    int             `json:"fuel_range_km"`
	DriveMode      string          `json:"drive_mode"`      // EV | HEV
	EnergyFeedback int             `json:"energy_feedback"` // 1=标准, 2=较大
	SpeedKmh       float64         `json:"speed_kmh"`
	Gear           string          `json:"gear"` // P | R | N | D
	IgnitionOn     bool            `json:"ignition_on"`
	Voltage12V     float64         `json:"voltage_12v"`
	TotalOdoKm     float64         `json:"total_odo_km"`
	HevOdoKm       float64         `json:"hev_odo_km"`
	DoorsLocked    bool            `json:"doors_locked"`
	Tyres          TyrePressures   `json:"tyres"`
	AC             ACState         `json:"ac"`
	Seats          SeatState       `json:"seats"`
	Windows        WindowState     `json:"windows"`
	Air            AirQualityState `json:"air"`
	DRLOn          bool            `json:"drl_on"`
	EngineVoiceSim bool            `json:"engine_voice_sim"`
	NavDestination string          `json:"nav_destination,omitempty"`
	CurrentSong    string          `json:"current_song,omitempty"`
	MediaPlaying   bool            `json:"media_playing"`
	VolumePct      int             `json:"volume_pct"`
	ActiveApp      string          `json:"active_app,omitempty"`
	DTCs           []string        `json:"dtcs"`
	UpdatedAt      time.Time       `json:"updated_at"`
}

// DefaultState builds a realistic parked 2022 BYD Han DM-i snapshot for trim ("121" or "242").
func DefaultState(trim string) VehicleState {
	if _, ok := TrimSpecs[trim]; !ok {
		trim = "121"
	}
	spec := TrimSpecs[trim]
	soc := 76
	evRange := int(math.Round(float64(spec.WLTCEVRangeKm) * float64(soc) / 100.0))
	return VehicleState{
		Trim:           trim,
		SOCPct:         soc,
		SOCTargetPct:   50,
		EVRangeKm:      evRange,
		FuelRangeKm:    680,
		DriveMode:      "EV",
		EnergyFeedback: 1,
		SpeedKmh:       0,
		Gear:           "P",
		IgnitionOn:     true,
		Voltage12V:     13.2,
		TotalOdoKm:     12860,
		HevOdoKm:       3120,
		DoorsLocked:    true,
		Tyres:          TyrePressures{FL: 250, FR: 250, RL: 248, RR: 249},
		AC: ACState{
			Power:          true,
			DriverTempC:    22,
			PassengerTempC: 23,
			WindLevel:      3,
			CycleMode:      "internal",
		},
		Seats: SeatState{
			DriverVent: 1,
		},
		Windows: WindowState{
			Sunshade: 40,
		},
		Air: AirQualityState{
			PM25Inside:  12,
			PM25Outside: 38,
			PurifierOn:  true,
			AnionOn:     true,
		},
		DRLOn:      true,
		VolumePct:  35,
		DTCs:       []string{},
		UpdatedAt:  time.Now().UTC(),
	}
}

// TripRecord captures one simulated P->D->P driving trip.
type TripRecord struct {
	StartMs     int64   `json:"start_ms"`
	EndMs       int64   `json:"end_ms"`
	DistanceKm  float64 `json:"distance_km"`
	EVKm        float64 `json:"ev_km"`
	HEVKm       float64 `json:"hev_km"`
	StartSOC    int     `json:"start_soc"`
	EndSOC      int     `json:"end_soc"`
	KWhUsed     float64 `json:"kwh_used"`
	KWhPer100Km float64 `json:"kwh_per_100km"`
	AvgSpeedKmh float64 `json:"avg_speed_kmh"`
	MaxSpeedKmh float64 `json:"max_speed_kmh"`
}

// ChargeRecord captures one simulated charging session.
type ChargeRecord struct {
	StartMs    int64   `json:"start_ms"`
	EndMs      int64   `json:"end_ms"`
	StartSOC   int     `json:"start_soc"`
	EndSOC     int     `json:"end_soc"`
	KWhAdded   float64 `json:"kwh_added"`
	PeakKW     float64 `json:"peak_kw"`
	FastCharge bool    `json:"fast_charge"`
}

// ParkedDrainRecord captures simulated parked vampire-drain telemetry across >=1h idle.
type ParkedDrainRecord struct {
	ParkedStartMs int64   `json:"parked_start_ms"`
	WakeMs        int64   `json:"wake_ms"`
	HoursParked   float64 `json:"hours_parked"`
	StartSOC      int     `json:"start_soc"`
	EndSOC        int     `json:"end_soc"`
	SOCDropPerDay float64 `json:"soc_drop_per_day"`
	Start12V      float64 `json:"start_12v"`
	End12V        float64 `json:"end_12v"`
}

// DailyBucket summarizes one day of DM-i mileage and energy usage.
type DailyBucket struct {
	Date           string  `json:"date"`
	TotalKm        float64 `json:"total_km"`
	EVKm           float64 `json:"ev_km"`
	HEVKm          float64 `json:"hev_km"`
	KWhUsed        float64 `json:"kwh_used"`
	ChargeKWhAdded float64 `json:"charge_kwh_added"`
	TripCount      int     `json:"trip_count"`
}

// SentryEvent logs one local parking-guard or 12V guardian transition.
type SentryEvent struct {
	Type      string    `json:"type"`
	Message   string    `json:"message"`
	Voltage12V float64  `json:"voltage_12v"`
	SOCPct    int       `json:"soc_pct"`
	Timestamp time.Time `json:"timestamp"`
}

// SentryState tracks the 12V battery guardian and local sentry arming state.
type SentryState struct {
	Armed               bool          `json:"armed"`
	AutoCutoffTriggered bool          `json:"auto_cutoff_triggered"`
	Events              []SentryEvent `json:"events"`
}

// InterconnectApp describes a verified CarPlay/AA/HiCar/CarLife/Carlink receiver package.
type InterconnectApp struct {
	Package  string `json:"pkg"`
	Label    string `json:"label"`
	Protocol string `json:"protocol"`
}

var interconnectCatalog = []InterconnectApp{
	{Package: "com.shihab.diplay", Label: "DiPlay (CarPlay)", Protocol: "diplay"},
	{Package: "com.shihab.diplay.hudtest", Label: "DiPlay HUD Test", Protocol: "diplay"},
	{Package: "com.andrerinas.headunitrevived", Label: "DiAuto / Open-Headunit (AA)", Protocol: "diauto"},
	{Package: "com.google.android.projection.gearhead", Label: "Android Auto", Protocol: "androidauto"},
	{Package: "com.byd.hicar", Label: "BYD HiCar", Protocol: "hicar"},
	{Package: "com.huawei.hicar", Label: "Huawei HiCar", Protocol: "hicar"},
	{Package: "com.baidu.carlifevehicle", Label: "Baidu CarLife+", Protocol: "carlife"},
	{Package: "com.baidu.carlife", Label: "Baidu CarLife", Protocol: "carlife"},
	{Package: "com.carlink.car", Label: "Carlink (ICCOA)", Protocol: "carlink"},
	{Package: "com.syu.carlink", Label: "SYU Carlink", Protocol: "carlink"},
	{Package: "cn.manstep.phonemirrorBox", Label: "AutoKit (PhoneMirrorBox)", Protocol: "autokit"},
	{Package: "com.zjinnova.zlink", Label: "ZLink", Protocol: "zlink"},
	{Package: "com.zjinnova.zlink5", Label: "ZLink 5", Protocol: "zlink"},
	{Package: "com.autokit", Label: "AutoKit", Protocol: "autokit"},
	{Package: "com.suding.speedplay", Label: "SpeedPlay", Protocol: "speedplay"},
	{Package: "com.tlink.carplay", Label: "TLink CarPlay", Protocol: "carplay"},
	{Package: "net.easyconn.carman", Label: "EasyConn / Carbit", Protocol: "carbit"},
	{Package: "com.carbit", Label: "CarbitLink", Protocol: "carbit"},
}

// Evaluate12VGuardian classifies auxiliary 12V and HV SOC health against Overdrive thresholds.
func Evaluate12VGuardian(voltage12V float64, socPct int) string {
	if (voltage12V > 1.0 && voltage12V < 11.8) || (socPct > 0 && socPct < 15) {
		return "CRITICAL_CUTOFF"
	}
	if (voltage12V > 1.0 && voltage12V < 12.2) || (socPct > 0 && socPct < 20) {
		return "LOW_WARN"
	}
	return "NORMAL"
}

// Config configures a Bridge instance.
type Config struct {
	Trim             string
	AndroidBridgeURL string
	BridgeToken      string
	AuthToken        string
	SafetyGate       *harness.SafetyGate
	Agent            *harness.Agent
	HTTPClient       *http.Client
	Scrubber         *harness.SecretScrubber
}

// Bridge exposes the 20 BYD Han DM-i tools, SafetyGate enforcement, Android proxy client,
// dsh-go/v1 HTTP server, /api/dsh/v1/* endpoints, and HTTP/stdio MCP JSON-RPC 2.0 server.
type Bridge struct {
	mu               sync.RWMutex
	state            VehicleState
	sentry           SentryState
	trips            []TripRecord
	charges          []ChargeRecord
	parkedDrains     []ParkedDrainRecord
	dailyBuckets     []DailyBucket
	lastFullChargeMs int64
	androidBridgeURL string
	bridgeToken      string
	authToken        string
	safetyGate       *harness.SafetyGate
	agent            *harness.Agent
	httpClient       *http.Client
	scrubber         *harness.SecretScrubber
	tools            []harness.ToolSpec
}

// New creates a Bridge with either simulator mode or Android bridge HTTP proxy mode.
func New(cfg Config) *Bridge {
	gate := cfg.SafetyGate
	if gate == nil {
		gate = harness.NewSafetyGate(nil)
	}
	scrubber := cfg.Scrubber
	if scrubber == nil {
		scrubber = harness.NewSecretScrubber()
	}
	scrubber.Register(cfg.AuthToken)
	scrubber.Register(cfg.BridgeToken)

	client := cfg.HTTPClient
	if client == nil {
		client = &http.Client{Timeout: 20 * time.Second}
	}

	st := DefaultState(cfg.Trim)
	trips, charges, drains, daily, lastFullMs := seedLedger(st.Trim, time.Now().UTC())
	b := &Bridge{
		state:            st,
		sentry:           SentryState{Events: []SentryEvent{}},
		trips:            trips,
		charges:          charges,
		parkedDrains:     drains,
		dailyBuckets:     daily,
		lastFullChargeMs: lastFullMs,
		androidBridgeURL: strings.TrimRight(strings.TrimSpace(cfg.AndroidBridgeURL), "/"),
		bridgeToken:      strings.TrimSpace(cfg.BridgeToken),
		authToken:        strings.TrimSpace(cfg.AuthToken),
		safetyGate:       gate,
		agent:            cfg.Agent,
		httpClient:       client,
		scrubber:         scrubber,
		tools:            buildToolSpecs(),
	}
	return b
}

func seedLedger(trim string, now time.Time) ([]TripRecord, []ChargeRecord, []ParkedDrainRecord, []DailyBucket, int64) {
	spec := TrimSpecs[trim]
	baseRate := 15.2
	if trim == "242" {
		baseRate = 15.8
	}
	dayMs := int64(24 * time.Hour / time.Millisecond)
	nowMs := now.UnixMilli()
	trips := []TripRecord{
		{StartMs: nowMs - 6*dayMs, EndMs: nowMs - 6*dayMs + 32*60*1000, DistanceKm: 18.4, EVKm: 18.4, StartSOC: 88, EndSOC: 73, KWhUsed: round2(18.4 * baseRate / 100), KWhPer100Km: baseRate, AvgSpeedKmh: 34.5, MaxSpeedKmh: 76},
		{StartMs: nowMs - 4*dayMs, EndMs: nowMs - 4*dayMs + 48*60*1000, DistanceKm: 36.2, EVKm: 28.0, HEVKm: 8.2, StartSOC: 82, EndSOC: 56, KWhUsed: round2(28.0 * (baseRate + 0.6) / 100), KWhPer100Km: round2(baseRate + 0.6), AvgSpeedKmh: 45.3, MaxSpeedKmh: 102},
		{StartMs: nowMs - 3*dayMs, EndMs: nowMs - 3*dayMs + 25*60*1000, DistanceKm: 14.0, EVKm: 14.0, StartSOC: 74, EndSOC: 63, KWhUsed: round2(14.0 * (baseRate - 0.5) / 100), KWhPer100Km: round2(baseRate - 0.5), AvgSpeedKmh: 33.6, MaxSpeedKmh: 68},
		{StartMs: nowMs - 2*dayMs, EndMs: nowMs - 2*dayMs + 38*60*1000, DistanceKm: 24.8, EVKm: 24.8, StartSOC: 95, EndSOC: 74, KWhUsed: round2(24.8 * (baseRate + 0.3) / 100), KWhPer100Km: round2(baseRate + 0.3), AvgSpeedKmh: 39.2, MaxSpeedKmh: 84},
		{StartMs: nowMs - dayMs, EndMs: nowMs - dayMs + 22*60*1000, DistanceKm: 12.6, EVKm: 12.6, StartSOC: 86, EndSOC: 76, KWhUsed: round2(12.6 * (baseRate - 0.3) / 100), KWhPer100Km: round2(baseRate - 0.3), AvgSpeedKmh: 34.4, MaxSpeedKmh: 65},
	}
	charges := []ChargeRecord{
		{StartMs: nowMs - 5*dayMs, EndMs: nowMs - 5*dayMs + 3*3600*1000, StartSOC: 32, EndSOC: 100, KWhAdded: round2(spec.BatteryKWh * 0.68), PeakKW: 6.6, FastCharge: false},
		{StartMs: nowMs - 2*dayMs - 3600*1000, EndMs: nowMs - 2*dayMs - 1200*1000, StartSOC: 45, EndSOC: 95, KWhAdded: round2(spec.BatteryKWh * 0.50), PeakKW: float64(spec.DCFastChargeKW), FastCharge: spec.DCFastChargeKW >= 15},
	}
	drains := []ParkedDrainRecord{
		{ParkedStartMs: nowMs - 36*3600*1000, WakeMs: nowMs - 24*3600*1000, HoursParked: 12.0, StartSOC: 77, EndSOC: 76, SOCDropPerDay: 2.0, Start12V: 12.7, End12V: 12.6},
	}
	daily := []DailyBucket{
		{Date: now.AddDate(0, 0, -6).Format("2006-01-02"), TotalKm: 18.4, EVKm: 18.4, KWhUsed: trips[0].KWhUsed, TripCount: 1},
		{Date: now.AddDate(0, 0, -5).Format("2006-01-02"), TotalKm: 0, ChargeKWhAdded: charges[0].KWhAdded},
		{Date: now.AddDate(0, 0, -4).Format("2006-01-02"), TotalKm: 36.2, EVKm: 28.0, HEVKm: 8.2, KWhUsed: trips[1].KWhUsed, TripCount: 1},
		{Date: now.AddDate(0, 0, -3).Format("2006-01-02"), TotalKm: 14.0, EVKm: 14.0, KWhUsed: trips[2].KWhUsed, TripCount: 1},
		{Date: now.AddDate(0, 0, -2).Format("2006-01-02"), TotalKm: 24.8, EVKm: 24.8, KWhUsed: trips[3].KWhUsed, ChargeKWhAdded: charges[1].KWhAdded, TripCount: 1},
		{Date: now.AddDate(0, 0, -1).Format("2006-01-02"), TotalKm: 12.6, EVKm: 12.6, KWhUsed: trips[4].KWhUsed, TripCount: 1},
		{Date: now.Format("2006-01-02"), TotalKm: 0},
	}
	return trips, charges, drains, daily, charges[0].EndMs
}

func round2(v float64) float64 {
	return math.Round(v*100) / 100
}

func (b *Bridge) appendSentryEventLocked(evType, msg string) {
	b.sentry.Events = append(b.sentry.Events, SentryEvent{
		Type:       evType,
		Message:    msg,
		Voltage12V: b.state.Voltage12V,
		SOCPct:     b.state.SOCPct,
		Timestamp:  time.Now().UTC(),
	})
	if len(b.sentry.Events) > 50 {
		b.sentry.Events = append([]SentryEvent(nil), b.sentry.Events[len(b.sentry.Events)-50:]...)
	}
}

// SetVoltage12V updates simulated 12V voltage and HV SOC (enforcing LOW_12V_CUTOFF if armed).
func (b *Bridge) SetVoltage12V(voltage12V float64, socPct int) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.state.Voltage12V = voltage12V
	if socPct >= 0 && socPct <= 100 {
		b.state.SOCPct = socPct
		spec := TrimSpecs[b.state.Trim]
		b.state.EVRangeKm = int(math.Round(float64(spec.WLTCEVRangeKm) * float64(socPct) / 100.0))
	}
	b.state.UpdatedAt = time.Now().UTC()
	if b.sentry.Armed && Evaluate12VGuardian(b.state.Voltage12V, b.state.SOCPct) == "CRITICAL_CUTOFF" {
		b.sentry.Armed = false
		b.sentry.AutoCutoffTriggered = true
		b.appendSentryEventLocked("LOW_12V_CUTOFF", fmt.Sprintf("12V 电压 %.2fV / SOC %d%% 触发保护阈值，已自动撤防", b.state.Voltage12V, b.state.SOCPct))
	}
}

// SetAgent attaches an Agent instance used by /api/dsh/v1/prompt and /api/dsh/v1/sessions.
func (b *Bridge) SetAgent(a *harness.Agent) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.agent = a
}

// SafetyGate returns the bridge's SafetyGate.
func (b *Bridge) SafetyGate() *harness.SafetyGate {
	return b.safetyGate
}

// ToolSpecs returns a copy of all 20 registered tool definitions.
func (b *Bridge) ToolSpecs() []harness.ToolSpec {
	out := make([]harness.ToolSpec, len(b.tools))
	copy(out, b.tools)
	return out
}

// State returns a snapshot of the simulated vehicle state.
func (b *Bridge) State() VehicleState {
	b.mu.RLock()
	defer b.mu.RUnlock()
	cp := b.state
	if len(b.state.DTCs) > 0 {
		cp.DTCs = append([]string(nil), b.state.DTCs...)
	} else {
		cp.DTCs = []string{}
	}
	return cp
}

// SetSpeedKmh updates simulated speed and gear (used in tests and cockpit demos).
func (b *Bridge) SetSpeedKmh(speed float64, gear string) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if speed < 0 {
		speed = 0
	}
	b.state.SpeedKmh = speed
	if gear != "" {
		b.state.Gear = strings.ToUpper(gear)
	} else if speed > 1.0 {
		b.state.Gear = "D"
	} else {
		b.state.Gear = "P"
	}
	b.state.UpdatedAt = time.Now().UTC()
}

// SetDTCs seeds simulated diagnostic trouble codes (for testing clear_dtc / diagnose).
func (b *Bridge) SetDTCs(dtcs []string) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.state.DTCs = append([]string(nil), dtcs...)
	b.state.UpdatedAt = time.Now().UTC()
}

// VehicleContext returns live speed/gear/ignition context for SafetyGate evaluation.
func (b *Bridge) VehicleContext() harness.VehicleContext {
	if b.androidBridgeURL != "" {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		if res, err := b.proxyToolCall(ctx, "byd_query_vehicle_status", map[string]any{"scope": "driving"}); err == nil {
			if data, ok := res["data"].(map[string]any); ok {
				if speed, hasSpeed := asNum(data["speed_kmh"]); hasSpeed && !math.IsNaN(speed) && !math.IsInf(speed, 0) && speed >= 0 {
					gear := toString(data["gear"], "UNKNOWN")
					return harness.VehicleContext{SpeedKmh: speed, Gear: gear, IgnitionOn: true}
				}
			}
		}
		// Never fall back to simulated parked state (0 km/h, P) in android-proxy mode.
		return harness.VehicleContext{SpeedKmh: math.NaN(), Gear: "UNKNOWN", IgnitionOn: false}
	}
	st := b.State()
	return harness.VehicleContext{
		SpeedKmh:   st.SpeedKmh,
		Gear:       st.Gear,
		IgnitionOn: st.IgnitionOn,
	}
}

// Mode returns "android-proxy" when forwarding to StradaOS, otherwise "simulator".
func (b *Bridge) Mode() string {
	if b.androidBridgeURL != "" {
		return "android-proxy"
	}
	return "simulator"
}

// IsLoopbackHost returns true when addr binds strictly to localhost/loopback.
func IsLoopbackHost(addr string) bool {
	host := addr
	if h, _, err := net.SplitHostPort(addr); err == nil {
		host = h
	}
	host = strings.Trim(strings.TrimSpace(host), "[]")
	if strings.EqualFold(host, "localhost") {
		return true
	}
	ip := net.ParseIP(host)
	return ip != nil && ip.IsLoopback()
}

// ExecuteTool executes one of the 16 tools.
// When invoked outside Agent.Run (e.g., via HTTP /dsh-go/v1/invoke or MCP tools/call),
// ExecuteToolGated applies SafetyGate enforcement first.
func (b *Bridge) ExecuteToolGated(ctx context.Context, name string, args map[string]any) (map[string]any, harness.SafetyDecision, error) {
	vctx := b.VehicleContext()
	decision := b.safetyGate.Evaluate(ctx, name, args, vctx)
	if !decision.Allowed {
		return map[string]any{
			"ok":    false,
			"error": decision.Reason,
			"tier":  decision.Tier.String(),
		}, decision, errors.New(decision.Reason)
	}
	res, err := b.ExecuteTool(ctx, name, decision.EffectiveArgs)
	if err != nil {
		return nil, decision, err
	}
	if decision.Downgraded && decision.Warning != "" {
		res["downgraded"] = true
		res["safety_warning"] = decision.Warning
	}
	return res, decision, nil
}

// ExecuteTool runs a tool assuming SafetyGate has already approved EffectiveArgs.
func (b *Bridge) ExecuteTool(ctx context.Context, name string, args map[string]any) (map[string]any, error) {
	if args == nil {
		args = map[string]any{}
	}
	if b.androidBridgeURL != "" {
		return b.proxyToolCall(ctx, name, args)
	}
	return b.execSimulatedTool(ctx, name, args)
}

func (b *Bridge) proxyToolCall(ctx context.Context, name string, args map[string]any) (map[string]any, error) {
	payload := map[string]any{
		"jsonrpc": "2.0",
		"id":      time.Now().UnixNano(),
		"method":  "tools/call",
		"params": map[string]any{
			"name":      name,
			"arguments": args,
		},
	}
	body, err := json.Marshal(payload)
	if err != nil {
		return nil, err
	}
	endpoint := b.androidBridgeURL + "/mcp"
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	if b.bridgeToken != "" {
		req.Header.Set("Authorization", "Bearer "+b.bridgeToken)
	}
	resp, err := b.httpClient.Do(req)
	if err != nil {
		return nil, fmt.Errorf("android bridge request failed: %s", b.scrubber.Scrub(err.Error()))
	}
	defer resp.Body.Close()

	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 2*1024*1024))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return nil, fmt.Errorf("android bridge HTTP %d: %s", resp.StatusCode, b.scrubber.Scrub(string(raw)))
	}
	var rpc struct {
		Result struct {
			Content []struct {
				Type string `json:"type"`
				Text string `json:"text"`
			} `json:"content"`
			IsError bool `json:"isError"`
		} `json:"result"`
		Error *struct {
			Code    int    `json:"code"`
			Message string `json:"message"`
		} `json:"error"`
	}
	if err := json.Unmarshal(raw, &rpc); err != nil {
		return nil, fmt.Errorf("decode android bridge MCP response: %w", err)
	}
	if rpc.Error != nil {
		return nil, fmt.Errorf("android bridge MCP error %d: %s", rpc.Error.Code, b.scrubber.Scrub(rpc.Error.Message))
	}
	if len(rpc.Result.Content) > 0 {
		var parsed map[string]any
		if err := json.Unmarshal([]byte(rpc.Result.Content[0].Text), &parsed); err == nil {
			if rpc.Result.IsError {
				msg := toString(parsed["error"], toString(parsed["message"], "android bridge tool error"))
				return parsed, errors.New(b.scrubber.Scrub(msg))
			}
			return b.scrubber.ScrubMap(parsed), nil
		}
		text := b.scrubber.Scrub(rpc.Result.Content[0].Text)
		if rpc.Result.IsError {
			return nil, errors.New(text)
		}
		return map[string]any{"ok": true, "summary": text}, nil
	}
	return map[string]any{"ok": !rpc.Result.IsError}, nil
}

func (b *Bridge) execSimulatedTool(ctx context.Context, name string, args map[string]any) (map[string]any, error) {
	switch name {
	case "byd_query_vehicle_status":
		st := b.State()
		spec := TrimSpecs[st.Trim]
		summary := fmt.Sprintf("2022 汉 DM-i %sKM：电量 %d%%（%s，纯电续航 %d km，燃油续航 %d km），车速 %.0f km/h %s挡，空调 %d/%d°C，胎压 %.2f/%.2f/%.2f/%.2f bar，车内 PM2.5 %d。",
			st.Trim, st.SOCPct, st.DriveMode, st.EVRangeKm, st.FuelRangeKm,
			st.SpeedKmh, st.Gear, st.AC.DriverTempC, st.AC.PassengerTempC,
			float64(st.Tyres.FL)/100.0, float64(st.Tyres.FR)/100.0, float64(st.Tyres.RL)/100.0, float64(st.Tyres.RR)/100.0,
			st.Air.PM25Inside)
		return map[string]any{
			"ok":      true,
			"summary": summary,
			"spec":    spec,
			"data":    st,
		}, nil

	case "byd_control_ac":
		b.mu.Lock()
		if v, ok := asBool(args["power"]); ok {
			b.state.AC.Power = v
		}
		if t, ok := asNum(args["temp_c"]); ok {
			temp := clampInt(int(math.Round(t)), 17, 32)
			zone := strings.ToLower(toString(args["zone"], "both"))
			if zone == "driver" || zone == "both" {
				b.state.AC.DriverTempC = temp
			}
			if zone == "passenger" || zone == "both" {
				b.state.AC.PassengerTempC = temp
			}
		}
		if t, ok := asNum(args["driver_temp_c"]); ok {
			b.state.AC.DriverTempC = clampInt(int(math.Round(t)), 17, 32)
		}
		if t, ok := asNum(args["passenger_temp_c"]); ok {
			b.state.AC.PassengerTempC = clampInt(int(math.Round(t)), 17, 32)
		}
		if w, ok := asNum(args["wind_level"]); ok {
			b.state.AC.WindLevel = clampInt(int(math.Round(w)), 1, 7)
		}
		if c := strings.ToLower(toString(args["cycle"], "")); c == "internal" || c == "external" {
			b.state.AC.CycleMode = c
		}
		if v, ok := asBool(args["front_defrost"]); ok {
			b.state.AC.FrontDefrost = v
		}
		if v, ok := asBool(args["rear_defrost"]); ok {
			b.state.AC.RearDefrost = v
		}
		b.state.UpdatedAt = time.Now().UTC()
		ac := b.state.AC
		b.mu.Unlock()
		powerLabel := "关闭"
		if ac.Power {
			powerLabel = "开启"
		}
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("空调已%s：主驾 %d°C / 副驾 %d°C，风量 %d 档，%s循环。", powerLabel, ac.DriverTempC, ac.PassengerTempC, ac.WindLevel, cycleLabel(ac.CycleMode)),
			"data":    ac,
		}, nil

	case "byd_control_seat_comfort":
		b.mu.Lock()
		seat := strings.ToLower(toString(args["seat"], "driver"))
		if v, ok := asNum(args["vent_level"]); ok {
			lv := clampInt(int(math.Round(v)), 0, 2)
			if seat == "driver" || seat == "both" {
				b.state.Seats.DriverVent = lv
				if lv > 0 {
					b.state.Seats.DriverHeat = 0
				}
			}
			if seat == "passenger" || seat == "both" {
				b.state.Seats.PassengerVent = lv
				if lv > 0 {
					b.state.Seats.PassengerHeat = 0
				}
			}
		}
		if v, ok := asNum(args["heat_level"]); ok {
			lv := clampInt(int(math.Round(v)), 0, 2)
			if seat == "driver" || seat == "both" {
				b.state.Seats.DriverHeat = lv
				if lv > 0 {
					b.state.Seats.DriverVent = 0
				}
			}
			if seat == "passenger" || seat == "both" {
				b.state.Seats.PassengerHeat = lv
				if lv > 0 {
					b.state.Seats.PassengerVent = 0
				}
			}
		}
		if sh, ok := asBool(args["steering_heat"]); ok {
			b.state.Seats.SteeringHeat = sh
		}
		b.state.UpdatedAt = time.Now().UTC()
		seats := b.state.Seats
		b.mu.Unlock()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("座椅舒适已更新：主驾通风%d/加热%d，副驾通风%d/加热%d，方向盘加热=%v。", seats.DriverVent, seats.DriverHeat, seats.PassengerVent, seats.PassengerHeat, seats.SteeringHeat),
			"data":    seats,
		}, nil

	case "byd_control_windows_sunroof":
		b.mu.Lock()
		target := strings.ToLower(toString(args["target"], "windows"))
		action := strings.ToLower(toString(args["action"], ""))
		setAllWindows := func(pct int) {
			p := clampInt(pct, 0, 100)
			b.state.Windows.FL, b.state.Windows.FR, b.state.Windows.RL, b.state.Windows.RR = p, p, p, p
		}
		switch action {
		case "close":
			if target == "windows" || target == "all" {
				setAllWindows(0)
			}
			if target == "sunroof" || target == "all" {
				b.state.Windows.Sunroof = 0
			}
			if target == "sunshade" || target == "all" {
				b.state.Windows.Sunshade = 0
			}
		case "ventilate":
			if target == "windows" || target == "all" {
				setAllWindows(15)
			}
			if target == "sunroof" || target == "all" {
				b.state.Windows.Sunroof = 15
			}
		case "open", "open_all", "full_open":
			if target == "windows" || target == "all" {
				setAllWindows(100)
			}
			if target == "sunroof" || target == "all" {
				b.state.Windows.Sunroof = 100
			}
			if target == "sunshade" || target == "all" {
				b.state.Windows.Sunshade = 100
			}
		}
		if p, ok := asNum(args["window_pct"]); ok {
			setAllWindows(int(math.Round(p)))
		}
		if p, ok := asNum(args["percent"]); ok && target == "windows" {
			setAllWindows(int(math.Round(p)))
		}
		if p, ok := asNum(args["sunroof_pct"]); ok {
			b.state.Windows.Sunroof = clampInt(int(math.Round(p)), 0, 100)
		}
		if p, ok := asNum(args["sunshade_pct"]); ok {
			b.state.Windows.Sunshade = clampInt(int(math.Round(p)), 0, 100)
		}
		b.state.UpdatedAt = time.Now().UTC()
		win := b.state.Windows
		b.mu.Unlock()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("车窗已调整至 %d%%，天窗 %d%%，遮阳帘 %d%%。", win.FL, win.Sunroof, win.Sunshade),
			"data":    win,
		}, nil

	case "byd_control_air_purifier":
		b.mu.Lock()
		if v, ok := asBool(args["purifier"]); ok {
			b.state.Air.PurifierOn = v
		}
		if v, ok := asBool(args["anion"]); ok {
			b.state.Air.AnionOn = v
		}
		if b.state.Air.PurifierOn && b.state.Air.PM25Inside > 10 {
			b.state.Air.PM25Inside = 10
		}
		b.state.UpdatedAt = time.Now().UTC()
		air := b.state.Air
		b.mu.Unlock()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("绿净空气系统：净化=%v，负离子=%v，车内 PM2.5=%d / 车外=%d。", air.PurifierOn, air.AnionOn, air.PM25Inside, air.PM25Outside),
			"data":    air,
		}, nil

	case "byd_control_driving_features":
		b.mu.Lock()
		if fb, ok := asNum(args["energy_feedback"]); ok {
			if int(math.Round(fb)) == 2 {
				b.state.EnergyFeedback = 2
			} else {
				b.state.EnergyFeedback = 1
			}
		}
		if soc, ok := asNum(args["soc_target"]); ok {
			b.state.SOCTargetPct = clampInt(int(math.Round(soc)), 25, 70)
		}
		if mode := strings.ToUpper(toString(args["drive_mode"], "")); mode == "EV" || mode == "HEV" {
			b.state.DriveMode = mode
		}
		if drl, ok := asBool(args["drl"]); ok {
			b.state.DRLOn = drl
		}
		if sim, ok := asBool(args["engine_voice_sim"]); ok {
			b.state.EngineVoiceSim = sim
		}
		b.state.UpdatedAt = time.Now().UTC()
		st := b.state
		b.mu.Unlock()
		fbLabel := "标准"
		if st.EnergyFeedback == 2 {
			fbLabel = "较大"
		}
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("驾驶设置已更新：%s 模式，SOC 保电目标 %d%%，动能回收：%s。", st.DriveMode, st.SOCTargetPct, fbLabel),
			"data": map[string]any{
				"drive_mode":       st.DriveMode,
				"soc_target_pct":   st.SOCTargetPct,
				"energy_feedback":  st.EnergyFeedback,
				"feedback_label":   fbLabel,
				"drl_on":           st.DRLOn,
				"engine_voice_sim": st.EngineVoiceSim,
			},
		}, nil

	case "byd_control_door_lock":
		action := strings.ToLower(toString(args["action"], "lock"))
		locked := action != "unlock"
		b.mu.Lock()
		b.state.DoorsLocked = locked
		b.state.UpdatedAt = time.Now().UTC()
		b.mu.Unlock()
		label := "已上锁"
		if !locked {
			label = "已解锁"
		}
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("全车门锁%s。", label),
			"data":    map[string]any{"doors_locked": locked, "action": action},
		}, nil

	case "china_navigate":
		dest := strings.TrimSpace(toString(args["destination"], ""))
		if dest == "" {
			return nil, errors.New("destination is required")
		}
		provider := toString(args["provider"], "amap")
		b.mu.Lock()
		b.state.NavDestination = dest
		b.state.UpdatedAt = time.Now().UTC()
		b.mu.Unlock()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("已通过 %s 发起导航前往：%s。", provider, dest),
			"data":    map[string]any{"destination": dest, "provider": provider, "coord_sys": "GCJ-02"},
		}, nil

	case "china_play_music":
		query := strings.TrimSpace(toString(args["query"], "轻音乐"))
		source := toString(args["source"], "汽水音乐")
		b.mu.Lock()
		b.state.CurrentSong = query
		b.state.MediaPlaying = true
		b.state.UpdatedAt = time.Now().UTC()
		b.mu.Unlock()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("正在通过 %s 播放：%s。", source, query),
			"data":    map[string]any{"query": query, "source": source, "playing": true},
		}, nil

	case "car_media_control":
		action := strings.ToLower(toString(args["action"], "toggle"))
		b.mu.Lock()
		switch action {
		case "play":
			b.state.MediaPlaying = true
		case "pause":
			b.state.MediaPlaying = false
		case "toggle":
			b.state.MediaPlaying = !b.state.MediaPlaying
		case "volume_up":
			b.state.VolumePct = clampInt(b.state.VolumePct+10, 0, 100)
		case "volume_down":
			b.state.VolumePct = clampInt(b.state.VolumePct-10, 0, 100)
		case "mute":
			b.state.VolumePct = 0
		}
		playing := b.state.MediaPlaying
		vol := b.state.VolumePct
		b.state.UpdatedAt = time.Now().UTC()
		b.mu.Unlock()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("媒体控制：%s（播放=%v，音量 %d%%）。", action, playing, vol),
			"data":    map[string]any{"action": action, "playing": playing, "volume_pct": vol},
		}, nil

	case "car_launch_app":
		app := strings.TrimSpace(toString(args["app"], ""))
		if app == "" {
			return nil, errors.New("app is required")
		}
		b.mu.Lock()
		b.state.ActiveApp = app
		b.state.UpdatedAt = time.Now().UTC()
		b.mu.Unlock()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("已启动车机应用：%s。", app),
			"data":    map[string]any{"app": app},
		}, nil

	case "obd_diagnose_health":
		action := strings.ToLower(toString(args["action"], "scan"))
		if action == "clear_dtc" {
			b.mu.Lock()
			cleared := len(b.state.DTCs)
			b.state.DTCs = []string{}
			b.state.UpdatedAt = time.Now().UTC()
			b.mu.Unlock()
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("已清除 %d 条 DTC 故障码。", cleared),
				"data":    map[string]any{"cleared_count": cleared, "dtcs": []string{}},
			}, nil
		}
		st := b.State()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("OBD 诊断完成：当前故障码 %d 条，12V 蓄电池 %.1fV，动力电池状态正常。", len(st.DTCs), st.Voltage12V),
			"data": map[string]any{
				"dtcs":        st.DTCs,
				"voltage_12v": st.Voltage12V,
				"status":      "healthy",
			},
		}, nil

	case "dmi_energy_advisor":
		st := b.State()
		spec := TrimSpecs[st.Trim]
		temp := toFloat(args["outdoor_temp_c"], 20)
		plannedKm := toFloat(args["planned_km"], 40)
		highway, _ := asBool(args["highway"])
		factor := 1.0
		if temp < -5 {
			factor = 0.72
		} else if temp < 5 {
			factor = 0.85
		}
		if highway {
			factor *= 0.88
		}
		estRange := int(math.Round(float64(spec.WLTCEVRangeKm) * (float64(st.SOCPct) / 100.0) * factor))
		recMode := "EV"
		recTarget := 25
		reason := "当前电量充足，建议纯电 EV 行驶降低能耗。"
		if highway && plannedKm > float64(estRange)*0.8 {
			recMode = "HEV"
			recTarget = 50
			reason = "高速长途建议切换 HEV 并设定 50% 强制/智能保电，避免馈电噪音与高速电耗。"
		} else if st.SOCPct < 30 {
			recMode = "HEV"
			recTarget = 35
			reason = "当前电量偏低，建议 HEV 行驶并尽快慢充至 100% 校准磷酸铁锂刀片电池。"
		}
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("能耗建议（%sKM，当前 %d%%，估算纯电 %d km）：推荐 %s 模式，保电目标 %d%%。%s", st.Trim, st.SOCPct, estRange, recMode, recTarget, reason),
			"data": map[string]any{
				"trim":                 st.Trim,
				"estimated_ev_km":      estRange,
				"recommended_mode":     recMode,
				"recommended_soc_pct":  recTarget,
				"outdoor_temp_c":       temp,
				"highway":              highway,
				"explanation":          reason,
				"vtol_power_kw":        spec.VTOLPowerKW,
				"fuel_l_per_100km":     spec.FuelLPer100Km,
			},
		}, nil

	case "dmi_maintenance_manager":
		st := b.State()
		nextOilHev := 5000.0 - math.Mod(st.HevOdoKm, 5000.0)
		nextFilterTotal := 20000.0 - math.Mod(st.TotalOdoKm, 20000.0)
		nextEhsOil := 40000.0 - math.Mod(st.TotalOdoKm, 40000.0)
		items := []map[string]any{
			{"name": "首保（3,500 km HEV / 6个月）", "status": statusLabel(st.HevOdoKm < 3500)},
			{"name": "机油机滤（每 5,000 km HEV / 12个月）", "remaining_km": int(math.Round(nextOilHev))},
			{"name": "空调/空气滤芯（每 20,000 km 总里程）", "remaining_km": int(math.Round(nextFilterTotal))},
			{"name": "刹车油/EHS 变速箱油（每 40,000 km 总里程）", "remaining_km": int(math.Round(nextEhsOil))},
			{"name": "磷酸铁锂刀片电池满电校准（每月慢充至100%）", "status": "建议定期执行"},
		}
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("DM-i 双里程保养：总里程 %.0f km / HEV 里程 %.0f km，距下次机油保养约 %.0f km HEV，距滤芯保养约 %.0f km。", st.TotalOdoKm, st.HevOdoKm, nextOilHev, nextFilterTotal),
			"data":    map[string]any{"total_odo_km": st.TotalOdoKm, "hev_odo_km": st.HevOdoKm, "items": items},
		}, nil

	case "china_weather_air":
		city := toString(args["city"], "北京")
		st := b.State()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("%s 天气（仿真）：晴 22°C，车外 PM2.5=%d（良），车内 PM2.5=%d（优），建议保持绿净开启。", city, st.Air.PM25Outside, st.Air.PM25Inside),
			"data": map[string]any{
				"city":         city,
				"condition":    "晴",
				"temp_c":       22,
				"pm25_outside": st.Air.PM25Outside,
				"pm25_inside":  st.Air.PM25Inside,
				"aqi_label":    "良",
			},
		}, nil

	case "dshgo_scene_macro":
		scene := strings.ToLower(strings.TrimSpace(toString(args["scene"], "rest")))
		steps := sceneSteps(scene)
		executed := make([]map[string]any, 0, len(steps))
		for _, step := range steps {
			// Route every sub-action through SafetyGate so e.g. away->lock stays speed-interlocked.
			subRes, _, subErr := b.ExecuteToolGated(ctx, step.tool, step.args)
			if subErr != nil {
				executed = append(executed, map[string]any{"tool": step.tool, "ok": false, "error": subErr.Error()})
			} else {
				executed = append(executed, map[string]any{"tool": step.tool, "ok": true, "summary": subRes["summary"]})
			}
		}
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("场景宏 [%s] 已执行 %d 个步骤。", scene, len(executed)),
			"data":    map[string]any{"scene": scene, "steps": executed},
		}, nil

	case "byd_trip_energy_ledger":
		summaryData := b.buildLedgerSummary()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("行程能耗账本（%sKM）：表显纯电续航 %d km，基于近期能耗估算实际续航 %d km（真实率 %.0f%%），滚动电耗 %.1f kWh/100km。", summaryData["trim"], summaryData["bms_ev_range_km"], summaryData["projected_ev_range_km"], toFloat(summaryData["range_realism_ratio"], 1.0)*100.0, summaryData["rolling_kwh_per_100km"]),
			"data":    summaryData,
		}, nil

	case "byd_sentry_guardian":
		action := strings.ToLower(strings.TrimSpace(toString(args["action"], "status")))
		b.mu.Lock()
		health := Evaluate12VGuardian(b.state.Voltage12V, b.state.SOCPct)
		switch action {
		case "arm":
			if health == "CRITICAL_CUTOFF" {
				b.sentry.Armed = false
				b.sentry.AutoCutoffTriggered = true
				b.appendSentryEventLocked("LOW_12V_CUTOFF", fmt.Sprintf("拒绝布防：当前 12V %.2fV / SOC %d%% 处于保护截止区间", b.state.Voltage12V, b.state.SOCPct))
				st := b.state
				sn := b.snapshotSentryLocked()
				b.mu.Unlock()
				return map[string]any{
					"ok":      false,
					"summary": fmt.Sprintf("无法开启哨兵守卫：当前 12V %.2fV / SOC %d%% 已触发防亏电截止保护（<11.8V 或 SOC<15%%）。", st.Voltage12V, st.SOCPct),
					"data": map[string]any{
						"armed":                 false,
						"health":                health,
						"voltage_12v":           st.Voltage12V,
						"soc_pct":               st.SOCPct,
						"auto_cutoff_triggered": sn.AutoCutoffTriggered,
						"thresholds":            guardianThresholds(),
						"event_count":           len(sn.Events),
						"events":                sn.Events,
					},
				}, nil
			}
			b.sentry.Armed = true
			b.sentry.AutoCutoffTriggered = false
			b.appendSentryEventLocked("SENTRY_ARMED", "已开启本地哨兵与 12V 电瓶保护")
		case "disarm":
			b.sentry.Armed = false
			b.appendSentryEventLocked("SENTRY_DISARMED", "已关闭本地哨兵守卫")
		}
		st := b.state
		sn := b.snapshotSentryLocked()
		b.mu.Unlock()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("哨兵守卫：已布防=%v，电池健康=%s（12V %.2fV / SOC %d%%），本地事件 %d 条。", sn.Armed, health, st.Voltage12V, st.SOCPct, len(sn.Events)),
			"data": map[string]any{
				"armed":                 sn.Armed,
				"health":                health,
				"voltage_12v":           st.Voltage12V,
				"soc_pct":               st.SOCPct,
				"auto_cutoff_triggered": sn.AutoCutoffTriggered,
				"thresholds":            guardianThresholds(),
				"event_count":           len(sn.Events),
				"events":                sn.Events,
			},
		}, nil

	case "byd_telemetry_push":
		// Security invariant: never accept caller-supplied webhook URLs.
		if _, hasURL := args["url"]; hasURL {
			return nil, errors.New("raw webhook url parameter is forbidden; configure webhook on host only")
		}
		action := strings.ToLower(strings.TrimSpace(toString(args["action"], "preview")))
		target := strings.ToLower(strings.TrimSpace(toString(args["target"], "configured")))
		switch target {
		case "configured", "wecom", "dingtalk", "feishu", "home_assistant", "abrp":
		default:
			return nil, fmt.Errorf("unsupported telemetry target %q", target)
		}
		note := strings.TrimSpace(toString(args["note"], ""))
		st := b.State()
		health := Evaluate12VGuardian(st.Voltage12V, st.SOCPct)
		ledger := b.buildLedgerSummary()
		payload := buildTelemetryPayload(target, st, ledger, note)
		if action == "push" {
			if health == "CRITICAL_CUTOFF" {
				return map[string]any{
					"ok":      false,
					"summary": fmt.Sprintf("已阻止遥测推送：当前 12V %.2fV / SOC %d%% 处于 CRITICAL_CUTOFF 保护状态。", st.Voltage12V, st.SOCPct),
					"data":    map[string]any{"target": target, "action": action, "health": health, "pushed": false, "payload": payload},
				}, nil
			}
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("仿真模式已生成 [%s] 遥测推送载荷（未配置外部 Webhook，未发起外网请求）。", target),
				"data":    map[string]any{"target": target, "action": action, "health": health, "pushed": false, "simulated": true, "payload": payload},
			}, nil
		}
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("已预览 [%s] 遥测载荷（SOC %d%%，12V %.2fV，健康=%s）。", target, st.SOCPct, st.Voltage12V, health),
			"data":    map[string]any{"target": target, "action": "preview", "health": health, "payload": payload},
		}, nil

	case "byd_split_interconnect":
		action := strings.ToLower(strings.TrimSpace(toString(args["action"], "detect")))
		switch action {
		case "detect":
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("已列出 %d 款已验证的手机互联接收端包名（DiPlay/DiAuto/Android Auto/HiCar/CarLife/Carlink/ZLink 等）。", len(interconnectCatalog)),
				"data":    map[string]any{"apps": interconnectCatalog, "simulated": true},
			}, nil
		case "interconnect":
			proto := strings.ToLower(strings.TrimSpace(toString(args["protocol"], toString(args["pkg"], "diplay"))))
			matched := resolveInterconnectApp(proto)
			b.mu.Lock()
			b.state.ActiveApp = matched.Package
			b.state.UpdatedAt = time.Now().UTC()
			b.mu.Unlock()
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("已模拟启动互联接收端：%s（%s）。", matched.Label, matched.Package),
				"data":    map[string]any{"action": "interconnect", "protocol": matched.Protocol, "pkg": matched.Package, "label": matched.Label, "simulated": true},
			}, nil
		case "split_screen":
			primary := strings.TrimSpace(toString(args["primary_pkg"], "com.autonavi.amapauto"))
			secondary := strings.TrimSpace(toString(args["secondary_pkg"], "com.luna.music.car"))
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("已模拟编排 DiLink 分屏：主屏 1/3=%s，副屏 2/3=%s。", primary, secondary),
				"data": map[string]any{
					"action":         "split_screen",
					"primary_pkg":    primary,
					"secondary_pkg":  secondary,
					"dilink_primary": "byd.intent.category.START_IVI_PRIMARY",
					"dilink_second":  "byd.intent.category.START_IVI_SECOND",
					"layout_ratio":   "1/3+2/3",
					"simulated":      true,
				},
			}, nil
		default:
			return nil, fmt.Errorf("unsupported byd_split_interconnect action %q", action)
		}

	default:
		return nil, fmt.Errorf("unknown tool: %s", name)
	}
}

func (b *Bridge) snapshotSentryLocked() SentryState {
	evs := make([]SentryEvent, len(b.sentry.Events))
	copy(evs, b.sentry.Events)
	return SentryState{
		Armed:               b.sentry.Armed,
		AutoCutoffTriggered: b.sentry.AutoCutoffTriggered,
		Events:              evs,
	}
}

func (b *Bridge) buildLedgerSummary() map[string]any {
	b.mu.RLock()
	st := b.state
	trips := append([]TripRecord(nil), b.trips...)
	charges := append([]ChargeRecord(nil), b.charges...)
	drains := append([]ParkedDrainRecord(nil), b.parkedDrains...)
	daily := append([]DailyBucket(nil), b.dailyBuckets...)
	lastFullMs := b.lastFullChargeMs
	b.mu.RUnlock()

	spec := TrimSpecs[st.Trim]
	var totalEVKm, totalKWh float64
	var recentEVKm, recentKWh float64
	for i := len(trips) - 1; i >= 0; i-- {
		t := trips[i]
		if t.EVKm > 0 && t.KWhUsed > 0 {
			totalEVKm += t.EVKm
			totalKWh += t.KWhUsed
			if recentEVKm < 50.0 {
				recentEVKm += t.EVKm
				recentKWh += t.KWhUsed
			}
		}
	}
	fallbackRate := 15.2
	if st.Trim == "242" {
		fallbackRate = 15.8
	}
	rollingRate := fallbackRate
	if totalEVKm > 0 {
		rollingRate = clampFloat(round2(totalKWh/totalEVKm*100.0), 9.0, 35.0)
	}
	recent50Rate := rollingRate
	if recentEVKm > 0 {
		recent50Rate = clampFloat(round2(recentKWh/recentEVKm*100.0), 9.0, 35.0)
	}
	usableKWh := spec.BatteryKWh * math.Max(0, float64(st.SOCPct-5)) / 100.0
	projectedRange := int(math.Round(usableKWh / rollingRate * 100.0))
	realism := 1.0
	if st.EVRangeKm > 0 {
		realism = round2(float64(projectedRange) / float64(st.EVRangeKm))
	}
	calDue := lastFullMs <= 0 || time.Now().UnixMilli()-lastFullMs > int64(30*24*time.Hour/time.Millisecond)

	return map[string]any{
		"trim":                     st.Trim,
		"bms_ev_range_km":          st.EVRangeKm,
		"projected_ev_range_km":    projectedRange,
		"range_realism_ratio":      realism,
		"rolling_kwh_per_100km":    rollingRate,
		"recent_50km_kwh_per_100km": recent50Rate,
		"lfp_calibration_due":      calDue,
		"trips":                    trips,
		"charges":                  charges,
		"parked_drains":            drains,
		"daily_7d":                 daily,
	}
}

func guardianThresholds() map[string]any {
	return map[string]any{
		"low_warn_v":          12.2,
		"critical_cutoff_v":   11.8,
		"low_warn_soc_pct":    20,
		"critical_cutoff_soc": 15,
	}
}

func buildTelemetryPayload(target string, st VehicleState, ledger map[string]any, note string) map[string]any {
	health := Evaluate12VGuardian(st.Voltage12V, st.SOCPct)
	projKm := ledger["projected_ev_range_km"]
	summary := fmt.Sprintf("2022 比亚迪汉 DM-i %sKM | SOC %d%% | 表显EV %dkm / 估算 %vkm | 12V %.2fV (%s) | 胎压 %d/%d/%d/%d kPa | PM2.5 %d",
		st.Trim, st.SOCPct, st.EVRangeKm, projKm, st.Voltage12V, health, st.Tyres.FL, st.Tyres.FR, st.Tyres.RL, st.Tyres.RR, st.Air.PM25Inside)
	if note != "" {
		summary += " | 备注：" + note
	}
	switch target {
	case "wecom":
		return map[string]any{"msgtype": "markdown", "markdown": map[string]any{"content": "**StradaOS 车况播报**\n" + summary}}
	case "dingtalk":
		return map[string]any{"msgtype": "markdown", "markdown": map[string]any{"title": "StradaOS 车况播报", "text": "### StradaOS 车况播报\n" + summary}}
	case "feishu":
		return map[string]any{"msg_type": "text", "content": map[string]any{"text": summary}}
	case "abrp":
		return map[string]any{
			"tlm": map[string]any{
				"utc":         time.Now().UTC().Unix(),
				"soc":         st.SOCPct,
				"speed":       st.SpeedKmh,
				"is_charging": false,
				"is_parked":   st.Gear == "P",
				"ext_temp":    22,
			},
		}
	default: // home_assistant / configured
		return map[string]any{
			"trim":                  st.Trim,
			"soc_pct":               st.SOCPct,
			"ev_range_km":           st.EVRangeKm,
			"projected_ev_range_km": projKm,
			"fuel_range_km":         st.FuelRangeKm,
			"voltage_12v":           st.Voltage12V,
			"battery_health":        health,
			"tyres_kpa":             st.Tyres,
			"pm25_inside":           st.Air.PM25Inside,
			"pm25_outside":          st.Air.PM25Outside,
			"doors_locked":          st.DoorsLocked,
			"ac_power":              st.AC.Power,
			"ac_driver_temp_c":      st.AC.DriverTempC,
			"speed_kmh":             st.SpeedKmh,
			"gear":                  st.Gear,
			"note":                  note,
		}
	}
}

func resolveInterconnectApp(query string) InterconnectApp {
	q := strings.ToLower(strings.TrimSpace(query))
	for _, app := range interconnectCatalog {
		if strings.EqualFold(app.Package, q) || app.Protocol == q {
			return app
		}
	}
	return interconnectCatalog[0]
}

func clampFloat(v, minV, maxV float64) float64 {
	if v < minV {
		return minV
	}
	if v > maxV {
		return maxV
	}
	return v
}

type macroStep struct {
	tool string
	args map[string]any
}

func sceneSteps(scene string) []macroStep {
	switch scene {
	case "cool", "速冷":
		return []macroStep{
			{tool: "byd_control_ac", args: map[string]any{"power": true, "temp_c": 18, "wind_level": 6, "cycle": "internal"}},
			{tool: "byd_control_seat_comfort", args: map[string]any{"seat": "both", "vent_level": 2}},
		}
	case "warm", "速暖":
		return []macroStep{
			{tool: "byd_control_ac", args: map[string]any{"power": true, "temp_c": 26, "wind_level": 4, "front_defrost": true}},
			{tool: "byd_control_seat_comfort", args: map[string]any{"seat": "driver", "heat_level": 2, "steering_heat": true}},
		}
	case "ventilate", "换气":
		return []macroStep{
			{tool: "byd_control_windows_sunroof", args: map[string]any{"target": "all", "action": "ventilate"}},
			{tool: "byd_control_air_purifier", args: map[string]any{"purifier": true, "anion": true}},
		}
	case "commute", "通勤":
		return []macroStep{
			{tool: "byd_control_driving_features", args: map[string]any{"drive_mode": "EV", "energy_feedback": 2}},
			{tool: "byd_control_ac", args: map[string]any{"power": true, "temp_c": 22, "wind_level": 3}},
			{tool: "byd_control_air_purifier", args: map[string]any{"purifier": true, "anion": true}},
		}
	case "away", "离车":
		return []macroStep{
			{tool: "byd_control_windows_sunroof", args: map[string]any{"target": "all", "action": "close"}},
			{tool: "byd_control_ac", args: map[string]any{"power": false}},
			{tool: "byd_control_door_lock", args: map[string]any{"action": "lock"}},
		}
	default: // rest / 午休 / home
		return []macroStep{
			{tool: "byd_control_ac", args: map[string]any{"power": true, "temp_c": 24, "wind_level": 2, "cycle": "external"}},
			{tool: "byd_control_windows_sunroof", args: map[string]any{"target": "sunshade", "sunshade_pct": 0}},
			{tool: "byd_control_air_purifier", args: map[string]any{"purifier": true, "anion": true}},
		}
	}
}

// Handler returns the HTTP handler serving /dsh-go/v1/*, /api/dsh/v1/*, and /mcp.
func (b *Bridge) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /dsh-go/v1/capabilities", b.handleCapabilities)
	mux.HandleFunc("GET /dsh-go/v1/contributions", b.handleContributions)
	mux.HandleFunc("GET /dsh-go/v1/views/byd.han.dmi/cockpit", b.handleCockpitView)
	mux.HandleFunc("GET /dsh-go/v1/views/byd.han.dmi/trips", b.handleTripsView)
	mux.HandleFunc("GET /dsh-go/v1/views/byd.han.dmi/sentry", b.handleSentryView)
	mux.HandleFunc("POST /dsh-go/v1/invoke", b.handleInvoke)
	mux.HandleFunc("GET /api/dsh/v1/sessions", b.handleSessions)
	mux.HandleFunc("POST /api/dsh/v1/prompt", b.handlePrompt)
	mux.HandleFunc("POST /mcp", b.handleMCPHTTP)

	if b.authToken == "" {
		return mux
	}
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !b.checkBearerAuth(r) {
			writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "unauthorized"})
			return
		}
		mux.ServeHTTP(w, r)
	})
}

func (b *Bridge) checkBearerAuth(r *http.Request) bool {
	hdr := strings.TrimSpace(r.Header.Get("Authorization"))
	if len(hdr) < 8 || !strings.EqualFold(hdr[:7], "Bearer ") {
		return false
	}
	token := strings.TrimSpace(hdr[7:])
	return subtle.ConstantTimeCompare([]byte(token), []byte(b.authToken)) == 1
}

func (b *Bridge) handleCapabilities(w http.ResponseWriter, _ *http.Request) {
	b.mu.RLock()
	provider := "offline"
	model := ""
	if b.agent != nil {
		provider = b.agent.Provider().Name()
		model = b.agent.Provider().Model()
	}
	b.mu.RUnlock()

	toolList := make([]map[string]any, 0, len(b.tools))
	for _, t := range b.tools {
		toolList = append(toolList, map[string]any{
			"name":        t.Name,
			"description": t.Description,
			"tier":        b.safetyGate.TierOf(t.Name).String(),
		})
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"protocol":     "dsh-go/v1",
		"plugin":       "byd.han.dmi",
		"version":      "1.1.0",
		"mode":         b.Mode(),
		"trim":         b.State().Trim,
		"provider":     provider,
		"model":        model,
		"families":     []string{"native-plugins", "mcp", "sessions"},
		"toolsCount":   len(b.tools),
		"tools":        toolList,
		"authRequired": b.authToken != "",
	})
}

func (b *Bridge) handleContributions(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"schemaVersion": "1",
		"pluginId":      "byd.han.dmi",
		"displayName":   "2022 比亚迪汉 DM-i",
		"views": []map[string]any{
			{
				"id":       "byd.han.dmi/cockpit",
				"title":    "汉 DM-i 座舱控制台",
				"endpoint": "/dsh-go/v1/views/byd.han.dmi/cockpit",
			},
			{
				"id":       "byd.han.dmi/trips",
				"title":    "行程与能耗账本",
				"endpoint": "/dsh-go/v1/views/byd.han.dmi/trips",
			},
			{
				"id":       "byd.han.dmi/sentry",
				"title":    "哨兵守卫与遥测",
				"endpoint": "/dsh-go/v1/views/byd.han.dmi/sentry",
			},
		},
		"actions": []map[string]any{
			{"id": "scene.cool", "label": "极速降温", "tool": "dshgo_scene_macro", "args": map[string]any{"scene": "cool"}},
			{"id": "scene.warm", "label": "冬季暖车", "tool": "dshgo_scene_macro", "args": map[string]any{"scene": "warm"}},
			{"id": "scene.ventilate", "label": "微开换气", "tool": "dshgo_scene_macro", "args": map[string]any{"scene": "ventilate"}},
			{"id": "scene.commute", "label": "通勤纯电", "tool": "dshgo_scene_macro", "args": map[string]any{"scene": "commute"}},
			{"id": "vehicle.status", "label": "刷新状态", "tool": "byd_query_vehicle_status", "args": map[string]any{"scope": "all"}},
		},
	})
}

func (b *Bridge) handleTripsView(w http.ResponseWriter, r *http.Request) {
	res, _, err := b.ExecuteToolGated(r.Context(), "byd_trip_energy_ledger", map[string]any{"scope": "summary"})
	if err != nil {
		writeJSON(w, http.StatusBadGateway, map[string]any{"ok": false, "error": b.scrubber.Scrub(err.Error())})
		return
	}
	data, _ := res["data"].(map[string]any)
	if data == nil {
		data = b.buildLedgerSummary()
	}
	calLabel := "无需校准"
	if due, _ := asBool(data["lfp_calibration_due"]); due {
		calLabel = "建议慢充至 100%"
	}
	view := map[string]any{
		"schemaVersion": "1",
		"viewId":        "byd.han.dmi/trips",
		"title":         "汉 DM-i 行程与能耗账本",
		"updatedAt":     time.Now().UTC().Format(time.RFC3339),
		"root": map[string]any{
			"type": "stack",
			"children": []map[string]any{
				{
					"type": "row",
					"children": []map[string]any{
						{"type": "metric", "label": "表显纯电", "value": fmt.Sprintf("%v km", data["bms_ev_range_km"]), "sub": "BMS"},
						{"type": "metric", "label": "实际估算", "value": fmt.Sprintf("%v km", data["projected_ev_range_km"]), "sub": fmt.Sprintf("真实率 %.0f%%", toFloat(data["range_realism_ratio"], 1.0)*100.0)},
						{"type": "metric", "label": "滚动电耗", "value": fmt.Sprintf("%.1f", toFloat(data["rolling_kwh_per_100km"], 0)), "sub": "kWh/100km"},
						{"type": "metric", "label": "近50km电耗", "value": fmt.Sprintf("%.1f", toFloat(data["recent_50km_kwh_per_100km"], 0)), "sub": "kWh/100km"},
					},
				},
				{
					"type":  "progress",
					"label": "续航达成率",
					"value": clampInt(int(math.Round(toFloat(data["range_realism_ratio"], 1.0)*100.0)), 0, 120),
					"max":   100,
					"unit":  "%",
				},
				{
					"type": "keyValue",
					"rows": []map[string]any{
						{"key": "车型版本", "value": fmt.Sprintf("%v KM", data["trim"])},
						{"key": "满电校准", "value": calLabel},
						{"key": "行程记录", "value": fmt.Sprintf("%d 条", sliceLen(data["trips"]))},
						{"key": "充电记录", "value": fmt.Sprintf("%d 条", sliceLen(data["charges"]))},
						{"key": "驻车掉电", "value": fmt.Sprintf("%d 条", sliceLen(data["parked_drains"]))},
					},
				},
				{
					"type": "actions",
					"items": []map[string]any{
						{"id": "trips.refresh", "label": "刷新账本", "tool": "byd_trip_energy_ledger", "args": map[string]any{"scope": "summary"}},
						{"id": "energy.advise", "label": "能耗建议", "tool": "dmi_energy_advisor", "args": map[string]any{}},
					},
				},
			},
		},
	}
	writeJSON(w, http.StatusOK, view)
}

func (b *Bridge) handleSentryView(w http.ResponseWriter, r *http.Request) {
	sentryRes, _, err := b.ExecuteToolGated(r.Context(), "byd_sentry_guardian", map[string]any{"action": "status"})
	if err != nil {
		writeJSON(w, http.StatusBadGateway, map[string]any{"ok": false, "error": b.scrubber.Scrub(err.Error())})
		return
	}
	previewRes, _, prevErr := b.ExecuteToolGated(r.Context(), "byd_telemetry_push", map[string]any{"action": "preview", "target": "configured"})
	if prevErr != nil {
		previewRes = map[string]any{"error": b.scrubber.Scrub(prevErr.Error())}
	}
	sData, _ := sentryRes["data"].(map[string]any)
	armedLabel := "已撤防"
	if armed, _ := asBool(sData["armed"]); armed {
		armedLabel = "布防中"
	}
	view := map[string]any{
		"schemaVersion": "1",
		"viewId":        "byd.han.dmi/sentry",
		"title":         "汉 DM-i 哨兵守卫与遥测",
		"updatedAt":     time.Now().UTC().Format(time.RFC3339),
		"root": map[string]any{
			"type": "stack",
			"children": []map[string]any{
				{
					"type": "row",
					"children": []map[string]any{
						{"type": "metric", "label": "守卫状态", "value": armedLabel, "sub": toString(sData["health"], "NORMAL")},
						{"type": "metric", "label": "12V 电压", "value": fmt.Sprintf("%.2f V", toFloat(sData["voltage_12v"], 0)), "sub": "截止 11.8V"},
						{"type": "metric", "label": "HV SOC", "value": fmt.Sprintf("%.0f%%", toFloat(sData["soc_pct"], 0)), "sub": "截止 15%"},
						{"type": "metric", "label": "本地事件", "value": fmt.Sprintf("%d", int(toFloat(sData["event_count"], 0))), "sub": "上限 50"},
					},
				},
				{
					"type": "keyValue",
					"rows": []map[string]any{
						{"key": "低电警告阈值", "value": "12.2V 或 SOC < 20%"},
						{"key": "自动截止阈值", "value": "11.8V 或 SOC < 15%"},
						{"key": "已触发自动撤防", "value": fmt.Sprintf("%v", sData["auto_cutoff_triggered"])},
						{"key": "遥测预览摘要", "value": toString(previewRes["summary"], "无")},
					},
				},
				{
					"type": "actions",
					"items": []map[string]any{
						{"id": "sentry.arm", "label": "开启哨兵", "tool": "byd_sentry_guardian", "args": map[string]any{"action": "arm"}},
						{"id": "sentry.disarm", "label": "关闭哨兵", "tool": "byd_sentry_guardian", "args": map[string]any{"action": "disarm"}},
						{"id": "telemetry.preview", "label": "预览遥测", "tool": "byd_telemetry_push", "args": map[string]any{"action": "preview", "target": "configured"}},
					},
				},
			},
		},
	}
	writeJSON(w, http.StatusOK, view)
}

func sliceLen(v any) int {
	switch s := v.(type) {
	case []TripRecord:
		return len(s)
	case []ChargeRecord:
		return len(s)
	case []ParkedDrainRecord:
		return len(s)
	case []any:
		return len(s)
	default:
		return 0
	}
}

func (b *Bridge) handleCockpitView(w http.ResponseWriter, _ *http.Request) {
	st := b.State()
	spec := TrimSpecs[st.Trim]
	fbLabel := "标准"
	if st.EnergyFeedback == 2 {
		fbLabel = "较大"
	}
	view := map[string]any{
		"schemaVersion": "1",
		"viewId":        "byd.han.dmi/cockpit",
		"title":         spec.Label,
		"updatedAt":     st.UpdatedAt.Format(time.RFC3339),
		"root": map[string]any{
			"type": "stack",
			"children": []map[string]any{
				{
					"type": "row",
					"children": []map[string]any{
						{"type": "metric", "label": "SOC 电量", "value": fmt.Sprintf("%d%%", st.SOCPct), "sub": st.DriveMode},
						{"type": "metric", "label": "纯电续航", "value": fmt.Sprintf("%d km", st.EVRangeKm), "sub": fmt.Sprintf("WLTC %d", spec.WLTCEVRangeKm)},
						{"type": "metric", "label": "燃油续航", "value": fmt.Sprintf("%d km", st.FuelRangeKm), "sub": fmt.Sprintf("%.1f L/100km", spec.FuelLPer100Km)},
						{"type": "metric", "label": "车速 / 挡位", "value": fmt.Sprintf("%.0f km/h", st.SpeedKmh), "sub": st.Gear + " 挡"},
					},
				},
				{
					"type":  "progress",
					"label": "刀片电池电量",
					"value": st.SOCPct,
					"max":   100,
					"unit":  "%",
				},
				{
					"type": "keyValue",
					"rows": []map[string]any{
						{"key": "动力系统", "value": fmt.Sprintf("%s / %s · %.1f kWh", spec.MotorCode, spec.EngineCode, spec.BatteryKWh)},
						{"key": "双区空调", "value": fmt.Sprintf("主驾 %d°C / 副驾 %d°C · 风量 %d 档", st.AC.DriverTempC, st.AC.PassengerTempC, st.AC.WindLevel)},
						{"key": "胎压 (245/45 R19)", "value": fmt.Sprintf("左前 %d / 右前 %d / 左后 %d / 右后 %d kPa", st.Tyres.FL, st.Tyres.FR, st.Tyres.RL, st.Tyres.RR)},
						{"key": "空气净化", "value": fmt.Sprintf("车内 PM2.5 %d / 车外 %d · 负离子=%v", st.Air.PM25Inside, st.Air.PM25Outside, st.Air.AnionOn)},
						{"key": "驾驶偏好", "value": fmt.Sprintf("保电目标 %d%% · 动能回收 %s", st.SOCTargetPct, fbLabel)},
						{"key": "门锁状态", "value": lockStatusLabel(st.DoorsLocked)},
					},
				},
				{
					"type": "actions",
					"items": []map[string]any{
						{"id": "cool", "label": "极速降温", "tool": "dshgo_scene_macro", "args": map[string]any{"scene": "cool"}},
						{"id": "warm", "label": "冬季暖车", "tool": "dshgo_scene_macro", "args": map[string]any{"scene": "warm"}},
						{"id": "ventilate", "label": "微开换气", "tool": "dshgo_scene_macro", "args": map[string]any{"scene": "ventilate"}},
						{"id": "energy", "label": "能耗建议", "tool": "dmi_energy_advisor", "args": map[string]any{}},
					},
				},
			},
		},
	}
	writeJSON(w, http.StatusOK, view)
}

func (b *Bridge) handleInvoke(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Tool      string         `json:"tool"`
		Name      string         `json:"name"`
		ActionID  string         `json:"actionId"`
		Args      map[string]any `json:"args"`
		Arguments map[string]any `json:"arguments"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "invalid JSON body"})
		return
	}
	tool := strings.TrimSpace(req.Tool)
	if tool == "" {
		tool = strings.TrimSpace(req.Name)
	}
	args := req.Args
	if args == nil {
		args = req.Arguments
	}
	if tool == "" && req.ActionID != "" {
		switch req.ActionID {
		case "scene.cool":
			tool, args = "dshgo_scene_macro", map[string]any{"scene": "cool"}
		case "scene.warm":
			tool, args = "dshgo_scene_macro", map[string]any{"scene": "warm"}
		case "scene.ventilate":
			tool, args = "dshgo_scene_macro", map[string]any{"scene": "ventilate"}
		case "scene.commute":
			tool, args = "dshgo_scene_macro", map[string]any{"scene": "commute"}
		case "vehicle.status":
			tool, args = "byd_query_vehicle_status", map[string]any{"scope": "all"}
		}
	}
	if tool == "" {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "tool name is required"})
		return
	}

	res, decision, err := b.ExecuteToolGated(r.Context(), tool, args)
	if err != nil {
		status := http.StatusInternalServerError
		if !decision.Allowed {
			status = http.StatusForbidden
		}
		writeJSON(w, status, map[string]any{
			"ok":       false,
			"tool":     tool,
			"tier":     decision.Tier.String(),
			"error":    b.scrubber.Scrub(err.Error()),
			"decision": decision,
		})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":         true,
		"tool":       tool,
		"tier":       decision.Tier.String(),
		"downgraded": decision.Downgraded,
		"warning":    decision.Warning,
		"result":     b.scrubber.ScrubMap(res),
	})
}

func (b *Bridge) handleSessions(w http.ResponseWriter, _ *http.Request) {
	b.mu.RLock()
	a := b.agent
	b.mu.RUnlock()
	if a == nil {
		writeJSON(w, http.StatusOK, map[string]any{"sessions": []any{}})
		return
	}
	s := a.Session()
	writeJSON(w, http.StatusOK, map[string]any{
		"sessions": []map[string]any{
			{
				"id":            s.SessionID(),
				"message_count": len(s.History()),
				"history_bytes": s.HistoryBytes(),
				"events":        s.Events(),
			},
		},
	})
}

func (b *Bridge) handlePrompt(w http.ResponseWriter, r *http.Request) {
	b.mu.RLock()
	a := b.agent
	b.mu.RUnlock()
	if a == nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]any{"ok": false, "error": "agent is not configured"})
		return
	}
	var req struct {
		Prompt string `json:"prompt"`
		Reset  bool   `json:"reset"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "invalid JSON body"})
		return
	}
	if req.Reset {
		if err := a.Reset(); err != nil {
			status := http.StatusInternalServerError
			if errors.Is(err, harness.ErrBusy) {
				status = http.StatusConflict
			}
			writeJSON(w, status, map[string]any{"ok": false, "error": err.Error()})
			return
		}
	}
	if strings.TrimSpace(req.Prompt) == "" {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "prompt is required"})
		return
	}
	res, err := a.Run(r.Context(), req.Prompt)
	if err != nil {
		status := http.StatusInternalServerError
		if errors.Is(err, harness.ErrBusy) {
			status = http.StatusConflict
		}
		writeJSON(w, status, map[string]any{
			"ok":     false,
			"error":  b.scrubber.Scrub(err.Error()),
			"result": res,
		})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":         true,
		"session_id": res.SessionID,
		"text":       res.Text,
		"reasoning":  res.Reasoning,
		"tool_calls": res.ToolCalls,
		"events":     res.Events,
		"usage":      res.Usage,
		"steps":      res.Steps,
	})
}

type rpcRequest struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id,omitempty"`
	Method  string          `json:"method"`
	Params  json.RawMessage `json:"params,omitempty"`
}

type rpcResponse struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id"`
	Result  any             `json:"result,omitempty"`
	Error   *rpcError       `json:"error,omitempty"`
}

type rpcError struct {
	Code    int    `json:"code"`
	Message string `json:"message"`
}

func (b *Bridge) handleMCPHTTP(w http.ResponseWriter, r *http.Request) {
	body, err := io.ReadAll(io.LimitReader(r.Body, 2<<20))
	if err != nil {
		writeJSON(w, http.StatusBadRequest, rpcResponse{JSONRPC: "2.0", ID: json.RawMessage("null"), Error: &rpcError{Code: -32700, Message: "read error"}})
		return
	}
	resp, hasResp := b.dispatchMCP(r.Context(), body)
	if !hasResp {
		w.WriteHeader(http.StatusAccepted)
		return
	}
	writeJSON(w, http.StatusOK, resp)
}

// ServeMCPStdio serves newline-delimited JSON-RPC 2.0 MCP traffic over r/w.
func (b *Bridge) ServeMCPStdio(ctx context.Context, r io.Reader, w io.Writer) error {
	scanner := bufio.NewScanner(r)
	scanner.Buffer(make([]byte, 0, 64*1024), 4*1024*1024)
	enc := json.NewEncoder(w)
	enc.SetEscapeHTML(false)

	for scanner.Scan() {
		if err := ctx.Err(); err != nil {
			return err
		}
		line := bytes.TrimSpace(scanner.Bytes())
		if len(line) == 0 {
			continue
		}
		resp, hasResp := b.dispatchMCP(ctx, line)
		if !hasResp {
			continue
		}
		if err := enc.Encode(resp); err != nil {
			return err
		}
	}
	return scanner.Err()
}

func (b *Bridge) dispatchMCP(ctx context.Context, raw []byte) (rpcResponse, bool) {
	var req rpcRequest
	if err := json.Unmarshal(raw, &req); err != nil {
		return rpcResponse{JSONRPC: "2.0", ID: json.RawMessage("null"), Error: &rpcError{Code: -32700, Message: "parse error"}}, true
	}
	if req.JSONRPC != "2.0" || strings.TrimSpace(req.Method) == "" {
		id := req.ID
		if len(id) == 0 {
			id = json.RawMessage("null")
		}
		return rpcResponse{JSONRPC: "2.0", ID: id, Error: &rpcError{Code: -32600, Message: "invalid JSON-RPC 2.0 request"}}, true
	}

	isNotification := len(bytes.TrimSpace(req.ID)) == 0
	switch req.Method {
	case "notifications/initialized":
		return rpcResponse{}, false

	case "initialize":
		if isNotification {
			return rpcResponse{}, false
		}
		return rpcResponse{
			JSONRPC: "2.0",
			ID:      req.ID,
			Result: map[string]any{
				"protocolVersion": "2024-11-05",
				"capabilities":    map[string]any{"tools": map[string]any{"listChanged": false}},
				"serverInfo":      map[string]any{"name": "dshgo-car-agent", "version": "1.1.0"},
			},
		}, true

	case "tools/list":
		if isNotification {
			return rpcResponse{}, false
		}
		mcpTools := make([]map[string]any, 0, len(b.tools))
		for _, t := range b.tools {
			mcpTools = append(mcpTools, map[string]any{
				"name":        t.Name,
				"description": t.Description,
				"inputSchema": t.Parameters,
			})
		}
		return rpcResponse{
			JSONRPC: "2.0",
			ID:      req.ID,
			Result:  map[string]any{"tools": mcpTools},
		}, true

	case "tools/call":
		if isNotification {
			return rpcResponse{}, false
		}
		var params struct {
			Name      string         `json:"name"`
			Arguments map[string]any `json:"arguments"`
		}
		if err := json.Unmarshal(req.Params, &params); err != nil || strings.TrimSpace(params.Name) == "" {
			return rpcResponse{JSONRPC: "2.0", ID: req.ID, Error: &rpcError{Code: -32602, Message: "invalid tools/call params"}}, true
		}
		res, _, err := b.ExecuteToolGated(ctx, params.Name, params.Arguments)
		if err != nil {
			errPayload, _ := json.Marshal(map[string]any{"ok": false, "error": b.scrubber.Scrub(err.Error())})
			return rpcResponse{
				JSONRPC: "2.0",
				ID:      req.ID,
				Result: map[string]any{
					"content": []map[string]any{{"type": "text", "text": string(errPayload)}},
					"isError": true,
				},
			}, true
		}
		outPayload, _ := json.Marshal(b.scrubber.ScrubMap(res))
		return rpcResponse{
			JSONRPC: "2.0",
			ID:      req.ID,
			Result: map[string]any{
				"content": []map[string]any{{"type": "text", "text": string(outPayload)}},
				"isError": false,
			},
		}, true

	default:
		if isNotification {
			return rpcResponse{}, false
		}
		return rpcResponse{JSONRPC: "2.0", ID: req.ID, Error: &rpcError{Code: -32601, Message: "method not found: " + req.Method}}, true
	}
}

func buildToolSpecs() []harness.ToolSpec {
	obj := func(props map[string]any, required ...string) map[string]any {
		s := map[string]any{"type": "object", "properties": props}
		if len(required) > 0 {
			s["required"] = required
		}
		return s
	}
	return []harness.ToolSpec{
		{Name: "byd_query_vehicle_status", Description: "查询 2022 比亚迪汉 DM-i 车辆状态（电量、续航、车速、挡位、胎压、空调、门窗、PM2.5）", Parameters: obj(map[string]any{"scope": map[string]any{"type": "string", "enum": []string{"all", "driving", "battery", "tyres", "ac"}}})},
		{Name: "byd_control_ac", Description: "控制汉 DM-i 双区空调（开关、17-32°C、风量1-7、内外循环、前后除霜）", Parameters: obj(map[string]any{"power": map[string]any{"type": "boolean"}, "temp_c": map[string]any{"type": "integer", "minimum": 17, "maximum": 32}, "driver_temp_c": map[string]any{"type": "integer"}, "passenger_temp_c": map[string]any{"type": "integer"}, "zone": map[string]any{"type": "string", "enum": []string{"driver", "passenger", "both"}}, "wind_level": map[string]any{"type": "integer", "minimum": 1, "maximum": 7}, "cycle": map[string]any{"type": "string", "enum": []string{"internal", "external"}}, "front_defrost": map[string]any{"type": "boolean"}, "rear_defrost": map[string]any{"type": "boolean"}})},
		{Name: "byd_control_seat_comfort", Description: "控制主副驾座椅通风/加热（0关/1低/2高）及方向盘加热", Parameters: obj(map[string]any{"seat": map[string]any{"type": "string", "enum": []string{"driver", "passenger", "both"}}, "vent_level": map[string]any{"type": "integer", "minimum": 0, "maximum": 2}, "heat_level": map[string]any{"type": "integer", "minimum": 0, "maximum": 2}, "steering_heat": map[string]any{"type": "boolean"}})},
		{Name: "byd_control_windows_sunroof", Description: "控制四门车窗、全景天窗与遮阳帘开度（>60km/h 全开自动降级为微开透气）", Parameters: obj(map[string]any{"target": map[string]any{"type": "string", "enum": []string{"windows", "sunroof", "sunshade", "all"}}, "action": map[string]any{"type": "string", "enum": []string{"open", "close", "ventilate"}}, "window_pct": map[string]any{"type": "integer", "minimum": 0, "maximum": 100}, "sunroof_pct": map[string]any{"type": "integer", "minimum": 0, "maximum": 100}, "sunshade_pct": map[string]any{"type": "integer", "minimum": 0, "maximum": 100}})},
		{Name: "byd_control_air_purifier", Description: "控制绿净 PM2.5 空气净化器与负离子发生器", Parameters: obj(map[string]any{"purifier": map[string]any{"type": "boolean"}, "anion": map[string]any{"type": "boolean"}})},
		{Name: "byd_control_driving_features", Description: "设置 EV/HEV 模式、SOC 保电目标、动能回收（1=标准/2=较大）、日行灯与声浪模拟器", Parameters: obj(map[string]any{"drive_mode": map[string]any{"type": "string", "enum": []string{"EV", "HEV"}}, "soc_target": map[string]any{"type": "integer", "minimum": 25, "maximum": 70}, "energy_feedback": map[string]any{"type": "integer", "enum": []int{1, 2}}, "drl": map[string]any{"type": "boolean"}, "engine_voice_sim": map[string]any{"type": "boolean"}})},
		{Name: "byd_control_door_lock", Description: "高风险：控制全车门锁（车速>1km/h 拒绝，驻车需驾驶员审批）", Parameters: obj(map[string]any{"action": map[string]any{"type": "string", "enum": []string{"lock", "unlock"}}}, "action")},
		{Name: "china_navigate", Description: "调用高德/百度车机版发起导航（GCJ-02 坐标系）", Parameters: obj(map[string]any{"destination": map[string]any{"type": "string"}, "provider": map[string]any{"type": "string", "enum": []string{"amap", "baidu", "byd"}}}, "destination")},
		{Name: "china_play_music", Description: "播放汽水音乐/QQ音乐/网易云音乐内容", Parameters: obj(map[string]any{"query": map[string]any{"type": "string"}, "source": map[string]any{"type": "string"}}, "query")},
		{Name: "car_media_control", Description: "控制媒体播放（play/pause/toggle/next/prev/volume_up/volume_down/mute）", Parameters: obj(map[string]any{"action": map[string]any{"type": "string"}}, "action")},
		{Name: "car_launch_app", Description: "启动车机应用（如高德、360全景 com.byd.avc、网易云等）", Parameters: obj(map[string]any{"app": map[string]any{"type": "string"}}, "app")},
		{Name: "obd_diagnose_health", Description: "扫描 OBD 故障码与 12V 电池健康；action=clear_dtc 为高风险需驻车审批", Parameters: obj(map[string]any{"action": map[string]any{"type": "string", "enum": []string{"scan", "clear_dtc"}}})},
		{Name: "dmi_energy_advisor", Description: "根据车型 121/242、SOC、温度与高速工况给出 EV/HEV 与保电建议", Parameters: obj(map[string]any{"outdoor_temp_c": map[string]any{"type": "number"}, "planned_km": map[string]any{"type": "number"}, "highway": map[string]any{"type": "boolean"}})},
		{Name: "dmi_maintenance_manager", Description: "查询 2022 汉 DM-i 双里程保养周期与磷酸铁锂满电校准提醒", Parameters: obj(map[string]any{"action": map[string]any{"type": "string", "enum": []string{"status"}}})},
		{Name: "china_weather_air", Description: "查询城市天气与车内外 PM2.5 空气质量对比建议", Parameters: obj(map[string]any{"city": map[string]any{"type": "string"}})},
		{Name: "dshgo_scene_macro", Description: "执行车载一键场景宏（cool/warm/ventilate/commute/rest/away）", Parameters: obj(map[string]any{"scene": map[string]any{"type": "string"}}, "scene")},
		{Name: "byd_trip_energy_ledger", Description: "查询 2022 汉 DM-i 行程账本、充电记录、驻车掉电与基于滚动电耗估算的实际纯电续航", Parameters: obj(map[string]any{"scope": map[string]any{"type": "string", "enum": []string{"summary", "trips", "charges", "daily_7d"}}})},
		{Name: "byd_sentry_guardian", Description: "管理本地哨兵守卫与 12V 电瓶保护（<12.2V 或 SOC<20% 警告，<11.8V 或 SOC<15% 自动撤防）", Parameters: obj(map[string]any{"action": map[string]any{"type": "string", "enum": []string{"status", "events", "arm", "disarm"}}})},
		{Name: "byd_telemetry_push", Description: "预览或向主机已配置渠道推送车况遥测（禁止传入原始 URL）", Parameters: obj(map[string]any{"action": map[string]any{"type": "string", "enum": []string{"preview", "push"}}, "target": map[string]any{"type": "string", "enum": []string{"configured", "wecom", "dingtalk", "feishu", "home_assistant", "abrp"}}, "note": map[string]any{"type": "string"}})},
		{Name: "byd_split_interconnect", Description: "检测/启动手机互联接收端（DiPlay/DiAuto/Android Auto/HiCar/CarLife/Carlink）或编排 DiLink 分屏（车速>30km/h 禁止分屏）", Parameters: obj(map[string]any{"action": map[string]any{"type": "string", "enum": []string{"detect", "interconnect", "split_screen"}}, "protocol": map[string]any{"type": "string"}, "primary_pkg": map[string]any{"type": "string"}, "secondary_pkg": map[string]any{"type": "string"}})},
	}
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	enc := json.NewEncoder(w)
	enc.SetEscapeHTML(false)
	_ = enc.Encode(v)
}

func clampInt(v, minV, maxV int) int {
	if v < minV {
		return minV
	}
	if v > maxV {
		return maxV
	}
	return v
}

func asNum(v any) (float64, bool) {
	switch n := v.(type) {
	case float64:
		return n, true
	case float32:
		return float64(n), true
	case int:
		return float64(n), true
	case int64:
		return float64(n), true
	case json.Number:
		f, err := n.Float64()
		return f, err == nil
	default:
		return 0, false
	}
}

func asBool(v any) (bool, bool) {
	b, ok := v.(bool)
	return b, ok
}

func toFloat(v any, def float64) float64 {
	if f, ok := asNum(v); ok {
		return f
	}
	return def
}

func toString(v any, def string) string {
	if s, ok := v.(string); ok && strings.TrimSpace(s) != "" {
		return s
	}
	return def
}

func cycleLabel(mode string) string {
	if mode == "external" {
		return "外"
	}
	return "内"
}

func statusLabel(pending bool) string {
	if pending {
		return "待执行"
	}
	return "已完成"
}

func lockStatusLabel(locked bool) string {
	if locked {
		return "已上锁"
	}
	return "已解锁"
}

// ValidateBridgeURL ensures an Android bridge URL is well-formed http/https.
func ValidateBridgeURL(raw string) error {
	if strings.TrimSpace(raw) == "" {
		return nil
	}
	u, err := url.Parse(raw)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return fmt.Errorf("invalid android bridge URL %q (expected http:// or https:// URL)", raw)
	}
	return nil
}
