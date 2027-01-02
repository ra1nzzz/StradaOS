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
	"regexp"
	"strings"
	"sync"
	"sync/atomic"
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
	ActiveApp              string          `json:"active_app,omitempty"`
	AmbientLightOn         bool            `json:"ambient_light_on"`
	AmbientLightBrightness int             `json:"ambient_light_brightness"`
	AmbientLightColor      string          `json:"ambient_light_color"`
	CabinLightOn           bool            `json:"cabin_light_on"`
	TrunkOpen              bool            `json:"trunk_open"`
	MirrorsFolded          bool            `json:"mirrors_folded"`
	ScreenBrightnessPct    int             `json:"screen_brightness_pct"`
	ScreenOrientation      string          `json:"screen_orientation"` // landscape | portrait
	ScreenOn               bool            `json:"screen_on"`
	DTCs                   []string        `json:"dtcs"`
	UpdatedAt              time.Time       `json:"updated_at"`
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
		DRLOn:                  true,
		VolumePct:              35,
		AmbientLightOn:         true,
		AmbientLightBrightness: 65,
		AmbientLightColor:      "冰海蓝",
		CabinLightOn:           false,
		TrunkOpen:              false,
		MirrorsFolded:          false,
		ScreenBrightnessPct:    75,
		ScreenOrientation:      "landscape",
		ScreenOn:               true,
		DTCs:                   []string{},
		UpdatedAt:              time.Now().UTC(),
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

// LayoutWidgetSpec describes one widget inside a HanSpace 2.0 cockpit column.
type LayoutWidgetSpec struct {
	Type         string         `json:"type"`
	HeightWeight float64        `json:"height_weight,omitempty"`
	Title        string         `json:"title,omitempty"`
	Params       map[string]any `json:"params,omitempty"`
}

// LayoutColumnSpec describes one vertical column of the HanSpace 2.0 cockpit.
type LayoutColumnSpec struct {
	Weight  float64            `json:"weight"`
	Widgets []LayoutWidgetSpec `json:"widgets"`
}

// LayoutThemeSpec configures cockpit frosted-glass theme values.
type LayoutThemeSpec struct {
	AccentHex      string  `json:"accent_hex"`
	GlassAlpha     float64 `json:"glass_alpha"`
	CornerRadiusDp int     `json:"corner_radius_dp"`
	WallpaperMode  string  `json:"wallpaper_mode,omitempty"`
	FloatingCards  *bool   `json:"floating_cards,omitempty"`
}

// CockpitLayoutSpec is the validated declarative JSON layout matching Android CockpitLayoutSpec.
type CockpitLayoutSpec struct {
	Version           int                `json:"version"`
	PresetID          string             `json:"preset_id"`
	Columns           []LayoutColumnSpec `json:"columns"`
	Theme             LayoutThemeSpec    `json:"theme"`
	FallbackTriggered bool               `json:"fallback_triggered,omitempty"`
	ValidationError   string             `json:"validation_error,omitempty"`
}

// WhaleState tracks the toggleable DeepSeek whale-girl persona, wake word, and voice engine mode.
type WhaleState struct {
	PersonaEnabled      bool   `json:"persona_enabled"`
	PersonaName         string `json:"persona_name"`
	Emotion             string `json:"emotion"`
	VoiceMode           string `json:"voice_mode"` // hybrid | realtime_ws
	Speaking            bool   `json:"speaking"`
	LastBubble          string `json:"last_bubble,omitempty"`
	WakeWord            string `json:"wake_word"`
	WakeEnabled         bool   `json:"wake_enabled"`
	ContinuousDialogSec int    `json:"continuous_dialog_sec"`
	NoWakeQuick         bool   `json:"nowake_quick"`
}

const (
	maxLayoutJSONBytes     = 32768
	maxLayoutUndoSteps     = 5
	defaultWakeWord        = "你好大肥鱼"
	defaultContinuousSec   = 15
	defaultWallpaperPreset = "live_ocean"
)

var (
	reAccentHex        = regexp.MustCompile(`^#[0-9A-Fa-f]{6}$`)
	reMirageID         = regexp.MustCompile(`^mirage:[A-Za-z0-9_-]{1,32}$`)
	allowedWidgetTypes = map[string]bool{
		"ai_pilot":          true,
		"amap_nav":          true,
		"music_lyrics":      true,
		"vehicle_telemetry": true,
		"ac_seat_quick":     true,
		"trip_energy":       true,
		"sentry_12v":        true,
		"weather_lunar":     true,
		"quick_apps":        true,
		"custom_card":       true,
		"spacer":            true,
	}
	allowedWallpaperModes = map[string]bool{
		"":               true,
		"live_ocean":     true,
		"live_starlight": true,
		"live_rain_neon": true,
		"live_dawn":      true,
		"video":          true,
	}
	allowedWhaleEmotions = map[string]bool{
		"neutral":      true,
		"smile":        true,
		"happy":        true,
		"shy_tsundere": true,
		"thinking_up":  true,
		"surprised":    true,
		"sleepy":       true,
		"alert":        true,
	}
	layoutPresetOrder = []string{
		"default_three_col",
		"nav_focus",
		"pilot_companion",
		"music_theater",
		"ev_geek",
		"parked_lounge",
	}
)

func boolPtr(v bool) *bool { return &v }

func isValidWallpaperMode(mode string) bool {
	m := strings.ToLower(strings.TrimSpace(mode))
	if allowedWallpaperModes[m] {
		return true
	}
	return reMirageID.MatchString(m)
}

func normalizeWakeWordCSV(input string) string {
	norm := strings.ReplaceAll(input, "，", ",")
	parts := strings.Split(norm, ",")
	kept := make([]string, 0, len(parts))
	for _, p := range parts {
		w := strings.TrimSpace(p)
		n := len([]rune(w))
		if n >= 2 && n <= 16 {
			kept = append(kept, w)
		}
	}
	if len(kept) == 0 {
		return defaultWakeWord
	}
	return strings.Join(kept, ",")
}

func defaultLayoutTheme() LayoutThemeSpec {
	return LayoutThemeSpec{
		AccentHex:      "#38BDF8",
		GlassAlpha:     0.72,
		CornerRadiusDp: 20,
		WallpaperMode:  "",
		FloatingCards:  boolPtr(true),
	}
}

func layoutPreset(id string) (CockpitLayoutSpec, bool) {
	switch strings.ToLower(strings.TrimSpace(id)) {
	case "default_three_col":
		return CockpitLayoutSpec{
			Version:  1,
			PresetID: "default_three_col",
			Theme:    defaultLayoutTheme(),
			Columns: []LayoutColumnSpec{
				{Weight: 0.28, Widgets: []LayoutWidgetSpec{{Type: "ai_pilot", HeightWeight: 1.0}}},
				{Weight: 0.44, Widgets: []LayoutWidgetSpec{{Type: "amap_nav", HeightWeight: 1.0}}},
				{Weight: 0.28, Widgets: []LayoutWidgetSpec{{Type: "music_lyrics", HeightWeight: 1.0}}},
			},
		}, true
	case "nav_focus":
		return CockpitLayoutSpec{
			Version:  1,
			PresetID: "nav_focus",
			Theme:    defaultLayoutTheme(),
			Columns: []LayoutColumnSpec{
				{Weight: 0.22, Widgets: []LayoutWidgetSpec{{Type: "ai_pilot", HeightWeight: 1.0}}},
				{Weight: 0.56, Widgets: []LayoutWidgetSpec{{Type: "amap_nav", HeightWeight: 1.0}}},
				{Weight: 0.22, Widgets: []LayoutWidgetSpec{
					{Type: "music_lyrics", HeightWeight: 0.55},
					{Type: "vehicle_telemetry", HeightWeight: 0.45},
				}},
			},
		}, true
	case "pilot_companion":
		return CockpitLayoutSpec{
			Version:  1,
			PresetID: "pilot_companion",
			Theme:    defaultLayoutTheme(),
			Columns: []LayoutColumnSpec{
				{Weight: 0.40, Widgets: []LayoutWidgetSpec{{Type: "ai_pilot", HeightWeight: 1.0}}},
				{Weight: 0.36, Widgets: []LayoutWidgetSpec{{Type: "amap_nav", HeightWeight: 1.0}}},
				{Weight: 0.24, Widgets: []LayoutWidgetSpec{{Type: "music_lyrics", HeightWeight: 1.0}}},
			},
		}, true
	case "music_theater":
		return CockpitLayoutSpec{
			Version:  1,
			PresetID: "music_theater",
			Theme:    defaultLayoutTheme(),
			Columns: []LayoutColumnSpec{
				{Weight: 0.24, Widgets: []LayoutWidgetSpec{{Type: "ai_pilot", HeightWeight: 1.0}}},
				{Weight: 0.32, Widgets: []LayoutWidgetSpec{{Type: "amap_nav", HeightWeight: 1.0}}},
				{Weight: 0.44, Widgets: []LayoutWidgetSpec{{Type: "music_lyrics", HeightWeight: 1.0}}},
			},
		}, true
	case "ev_geek":
		return CockpitLayoutSpec{
			Version:  1,
			PresetID: "ev_geek",
			Theme:    defaultLayoutTheme(),
			Columns: []LayoutColumnSpec{
				{Weight: 0.28, Widgets: []LayoutWidgetSpec{
					{Type: "ai_pilot", HeightWeight: 0.6},
					{Type: "ac_seat_quick", HeightWeight: 0.4},
				}},
				{Weight: 0.40, Widgets: []LayoutWidgetSpec{{Type: "amap_nav", HeightWeight: 1.0}}},
				{Weight: 0.32, Widgets: []LayoutWidgetSpec{
					{Type: "vehicle_telemetry", HeightWeight: 0.36},
					{Type: "trip_energy", HeightWeight: 0.34},
					{Type: "sentry_12v", HeightWeight: 0.30},
				}},
			},
		}, true
	case "parked_lounge":
		return CockpitLayoutSpec{
			Version:  1,
			PresetID: "parked_lounge",
			Theme: LayoutThemeSpec{
				AccentHex:      "#38BDF8",
				GlassAlpha:     0.60,
				CornerRadiusDp: 24,
				WallpaperMode:  "live_ocean",
				FloatingCards:  boolPtr(true),
			},
			Columns: []LayoutColumnSpec{
				{Weight: 0.30, Widgets: []LayoutWidgetSpec{{Type: "ai_pilot", HeightWeight: 1.0}}},
				{Weight: 0.40, Widgets: []LayoutWidgetSpec{{Type: "spacer", HeightWeight: 1.0}}},
				{Weight: 0.30, Widgets: []LayoutWidgetSpec{
					{Type: "weather_lunar", HeightWeight: 0.44},
					{Type: "music_lyrics", HeightWeight: 0.56},
				}},
			},
		}, true
	default:
		return CockpitLayoutSpec{}, false
	}
}

func defaultThreeColLayout() CockpitLayoutSpec {
	p, _ := layoutPreset("default_three_col")
	return p
}

func fallbackLayout(reason string) CockpitLayoutSpec {
	fb := defaultThreeColLayout()
	fb.FallbackTriggered = true
	fb.ValidationError = reason
	return fb
}

func cloneLayout(in CockpitLayoutSpec) CockpitLayoutSpec {
	cp := in
	if in.Theme.FloatingCards != nil {
		cp.Theme.FloatingCards = boolPtr(*in.Theme.FloatingCards)
	}
	cp.Columns = make([]LayoutColumnSpec, len(in.Columns))
	for i, c := range in.Columns {
		ws := make([]LayoutWidgetSpec, len(c.Widgets))
		for j, w := range c.Widgets {
			wc := w
			if w.Params != nil {
				p := make(map[string]any, len(w.Params))
				for k, v := range w.Params {
					p[k] = v
				}
				wc.Params = p
			}
			ws[j] = wc
		}
		cp.Columns[i] = LayoutColumnSpec{Weight: c.Weight, Widgets: ws}
	}
	return cp
}

func validateOrFallbackLayout(raw []byte) CockpitLayoutSpec {
	if len(raw) == 0 {
		return fallbackLayout("layout JSON is empty")
	}
	if len(raw) > maxLayoutJSONBytes {
		return fallbackLayout(fmt.Sprintf("layout JSON exceeds %d bytes", maxLayoutJSONBytes))
	}
	var spec CockpitLayoutSpec
	if err := json.Unmarshal(raw, &spec); err != nil {
		return fallbackLayout("invalid layout JSON: " + err.Error())
	}
	if len(spec.Columns) < 1 || len(spec.Columns) > 4 {
		return fallbackLayout(fmt.Sprintf("column count %d out of range [1..4]", len(spec.Columns)))
	}
	totalWeight := 0.0
	for i := range spec.Columns {
		col := &spec.Columns[i]
		if len(col.Widgets) < 1 || len(col.Widgets) > 4 {
			return fallbackLayout(fmt.Sprintf("column %d widget count %d out of range [1..4]", i, len(col.Widgets)))
		}
		if math.IsNaN(col.Weight) || math.IsInf(col.Weight, 0) || col.Weight < 0.15 {
			col.Weight = 0.15
		}
		totalWeight += col.Weight
		for j := range col.Widgets {
			w := &col.Widgets[j]
			if !allowedWidgetTypes[w.Type] {
				return fallbackLayout(fmt.Sprintf("unknown widget type %q", w.Type))
			}
			if math.IsNaN(w.HeightWeight) || math.IsInf(w.HeightWeight, 0) || w.HeightWeight <= 0 {
				w.HeightWeight = 1.0
			}
		}
	}
	if totalWeight > 0 {
		for i := range spec.Columns {
			spec.Columns[i].Weight = round2(spec.Columns[i].Weight / totalWeight)
		}
	}
	if spec.Theme.AccentHex == "" {
		spec.Theme.AccentHex = defaultLayoutTheme().AccentHex
	}
	if !reAccentHex.MatchString(spec.Theme.AccentHex) {
		return fallbackLayout(fmt.Sprintf("invalid accent_hex %q", spec.Theme.AccentHex))
	}
	if spec.Theme.GlassAlpha == 0 {
		spec.Theme.GlassAlpha = defaultLayoutTheme().GlassAlpha
	}
	spec.Theme.GlassAlpha = clampFloat(spec.Theme.GlassAlpha, 0.35, 0.95)
	if spec.Theme.CornerRadiusDp == 0 {
		spec.Theme.CornerRadiusDp = defaultLayoutTheme().CornerRadiusDp
	}
	spec.Theme.CornerRadiusDp = clampInt(spec.Theme.CornerRadiusDp, 8, 32)
	if spec.Theme.WallpaperMode != "" && !isValidWallpaperMode(spec.Theme.WallpaperMode) {
		return fallbackLayout(fmt.Sprintf("invalid wallpaper_mode %q", spec.Theme.WallpaperMode))
	}
	if spec.Theme.FloatingCards == nil {
		spec.Theme.FloatingCards = boolPtr(true)
	}
	spec.Version = 1
	if strings.TrimSpace(spec.PresetID) == "" {
		spec.PresetID = "custom"
	}
	spec.FallbackTriggered = false
	spec.ValidationError = ""
	return spec
}

func composeLayoutFromArgs(base CockpitLayoutSpec, args map[string]any) CockpitLayoutSpec {
	if rawLayout, ok := args["layout"]; ok && rawLayout != nil {
		if s, isStr := rawLayout.(string); isStr {
			return validateOrFallbackLayout([]byte(s))
		}
		b, err := json.Marshal(rawLayout)
		if err != nil {
			return fallbackLayout("marshal layout object: " + err.Error())
		}
		return validateOrFallbackLayout(b)
	}
	if rawJSON, ok := args["layout_json"].(string); ok && strings.TrimSpace(rawJSON) != "" {
		return validateOrFallbackLayout([]byte(rawJSON))
	}

	next := cloneLayout(base)
	next.PresetID = "custom"
	if len(next.Columns) < 3 {
		next = defaultThreeColLayout()
		next.PresetID = "custom"
	}
	if w, ok := asNum(args["left_weight"]); ok {
		next.Columns[0].Weight = w
	}
	if w, ok := asNum(args["center_weight"]); ok {
		next.Columns[1].Weight = w
	}
	if w, ok := asNum(args["right_weight"]); ok {
		next.Columns[2].Weight = w
	}
	if wt, ok := args["left_widget"].(string); ok && strings.TrimSpace(wt) != "" {
		next.Columns[0].Widgets = []LayoutWidgetSpec{{Type: strings.TrimSpace(wt), HeightWeight: 1.0}}
	}
	if wt, ok := args["center_widget"].(string); ok && strings.TrimSpace(wt) != "" {
		next.Columns[1].Widgets = []LayoutWidgetSpec{{Type: strings.TrimSpace(wt), HeightWeight: 1.0}}
	}
	if wt, ok := args["right_widget"].(string); ok && strings.TrimSpace(wt) != "" {
		next.Columns[2].Widgets = []LayoutWidgetSpec{{Type: strings.TrimSpace(wt), HeightWeight: 1.0}}
	}
	if accent, ok := args["accent"].(string); ok && strings.TrimSpace(accent) != "" {
		next.Theme.AccentHex = strings.TrimSpace(accent)
	}
	if accent, ok := args["accent_hex"].(string); ok && strings.TrimSpace(accent) != "" {
		next.Theme.AccentHex = strings.TrimSpace(accent)
	}
	if alpha, ok := asNum(args["glass_alpha"]); ok {
		next.Theme.GlassAlpha = alpha
	}
	if rad, ok := asNum(args["corner_radius_dp"]); ok {
		next.Theme.CornerRadiusDp = int(math.Round(rad))
	}
	if wm, ok := args["wallpaper_mode"].(string); ok {
		next.Theme.WallpaperMode = strings.ToLower(strings.TrimSpace(wm))
	}
	if fc, ok := asBool(args["floating_cards"]); ok {
		next.Theme.FloatingCards = boolPtr(fc)
	}
	b, _ := json.Marshal(next)
	return validateOrFallbackLayout(b)
}

func defaultWhaleState() WhaleState {
	return WhaleState{
		PersonaEnabled:      true,
		PersonaName:         "DeepSeek 鲸鱼娘（大肥鱼）",
		Emotion:             "smile",
		VoiceMode:           "hybrid",
		Speaking:            false,
		LastBubble:          "主人，我在听呢～",
		WakeWord:            defaultWakeWord,
		WakeEnabled:         true,
		ContinuousDialogSec: defaultContinuousSec,
		NoWakeQuick:         true,
	}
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

// MemoryItem stores one scrubbed long-term memory entry in the Go DSH-Go host contract.
type MemoryItem struct {
	ID        string `json:"id"`
	Tag       string `json:"tag"`
	Text      string `json:"text"`
	Source    string `json:"source"`
	UpdatedMs int64  `json:"updated_ms"`
}

// ProactiveFeedbackItem records a user response to a PA suggestion (accepted/dismissed/expired).
type ProactiveFeedbackItem struct {
	SuggestionID string `json:"suggestion_id"`
	Outcome      string `json:"outcome"`
	Source       string `json:"source"`
	TimestampMs  int64  `json:"timestamp_ms"`
}

// Bridge exposes the 23 BYD Han DM-i tools, SafetyGate enforcement, Android proxy client,
// dsh-go/v1 HTTP server, /api/dsh/v1/* endpoints (prompt/sessions/memory/proactive), and MCP JSON-RPC 2.0 server.
type Bridge struct {
	mu                sync.RWMutex
	state             VehicleState
	sentry            SentryState
	layout            CockpitLayoutSpec
	layoutUndo        []CockpitLayoutSpec
	autoDriveLayout   bool
	drivingPreset     string
	wallpaperMode     string
	whale             WhaleState
	trips             []TripRecord
	charges           []ChargeRecord
	parkedDrains      []ParkedDrainRecord
	dailyBuckets      []DailyBucket
	lastFullChargeMs  int64
	memSeq            atomic.Uint64
	memories          []MemoryItem
	turnCaptures      []MemoryItem
	proactiveFeedback []ProactiveFeedbackItem
	androidBridgeURL  string
	bridgeToken       string
	authToken         string
	safetyGate        *harness.SafetyGate
	agent             *harness.Agent
	httpClient        *http.Client
	scrubber          *harness.SecretScrubber
	tools             []harness.ToolSpec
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
		state:             st,
		sentry:            SentryState{Events: []SentryEvent{}},
		layout:            defaultThreeColLayout(),
		layoutUndo:        []CockpitLayoutSpec{},
		autoDriveLayout:   true,
		drivingPreset:     "default_three_col",
		wallpaperMode:     defaultWallpaperPreset,
		whale:             defaultWhaleState(),
		trips:             trips,
		charges:           charges,
		parkedDrains:      drains,
		dailyBuckets:      daily,
		lastFullChargeMs:  lastFullMs,
		memories:          []MemoryItem{},
		proactiveFeedback: []ProactiveFeedbackItem{},
		androidBridgeURL:  strings.TrimRight(strings.TrimSpace(cfg.AndroidBridgeURL), "/"),
		bridgeToken:       strings.TrimSpace(cfg.BridgeToken),
		authToken:         strings.TrimSpace(cfg.AuthToken),
		safetyGate:        gate,
		agent:             cfg.Agent,
		httpClient:        client,
		scrubber:          scrubber,
		tools:             buildToolSpecs(),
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

// ExecuteToolGated applies SafetyGate enforcement before executing one of the 23 tools
// (used when invoked outside Agent.Run, e.g., via HTTP /dsh-go/v1/invoke or MCP tools/call).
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

	case "cockpit_layout_compose":
		action := strings.ToLower(strings.TrimSpace(toString(args["action"], "get")))
		b.mu.Lock()
		pushUndoLocked := func(prev CockpitLayoutSpec) {
			b.layoutUndo = append(b.layoutUndo, cloneLayout(prev))
			if len(b.layoutUndo) > maxLayoutUndoSteps {
				b.layoutUndo = append([]CockpitLayoutSpec(nil), b.layoutUndo[len(b.layoutUndo)-maxLayoutUndoSteps:]...)
			}
		}
		switch action {
		case "list_presets":
			presets := make([]map[string]any, 0, len(layoutPresetOrder))
			for _, id := range layoutPresetOrder {
				p, _ := layoutPreset(id)
				presets = append(presets, map[string]any{"preset_id": id, "columns": p.Columns, "theme": p.Theme})
			}
			cur := cloneLayout(b.layout)
			undoDepth := len(b.layoutUndo)
			autoAdapt := b.autoDriveLayout
			wm := b.wallpaperMode
			b.mu.Unlock()
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("共有 %d 个座舱布局预设：default_three_col、nav_focus、pilot_companion、music_theater、ev_geek、parked_lounge。", len(presets)),
				"data":    map[string]any{"presets": presets, "current": cur, "undo_depth": undoDepth, "auto_drive_layout": autoAdapt, "wallpaper_mode": wm},
			}, nil
		case "get":
			cur := cloneLayout(b.layout)
			undoDepth := len(b.layoutUndo)
			autoAdapt := b.autoDriveLayout
			wm := b.wallpaperMode
			b.mu.Unlock()
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("当前座舱布局：%s（%d 栏，壁纸 %s，驾驶态自适应=%v，可撤销 %d 步）。", cur.PresetID, len(cur.Columns), wm, autoAdapt, undoDepth),
				"data":    map[string]any{"layout": cur, "undo_depth": undoDepth, "auto_drive_layout": autoAdapt, "wallpaper_mode": wm},
			}, nil
		case "preset":
			pid := strings.ToLower(strings.TrimSpace(toString(args["preset_id"], "default_three_col")))
			preset, ok := layoutPreset(pid)
			if !ok {
				b.mu.Unlock()
				return nil, fmt.Errorf("unknown layout preset %q", pid)
			}
			pushUndoLocked(b.layout)
			b.layout = preset
			if pid != "parked_lounge" {
				b.drivingPreset = pid
			}
			cur := cloneLayout(b.layout)
			undoDepth := len(b.layoutUndo)
			b.mu.Unlock()
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("已切换座舱布局预设：%s（可撤销 %d 步）。", cur.PresetID, undoDepth),
				"data":    map[string]any{"layout": cur, "undo_depth": undoDepth},
			}, nil
		case "compose":
			next := composeLayoutFromArgs(b.layout, args)
			pushUndoLocked(b.layout)
			b.layout = next
			if next.Theme.WallpaperMode != "" {
				b.wallpaperMode = next.Theme.WallpaperMode
			}
			cur := cloneLayout(b.layout)
			undoDepth := len(b.layoutUndo)
			b.mu.Unlock()
			summary := fmt.Sprintf("已应用自定义座舱布局：%s（%d 栏）。", cur.PresetID, len(cur.Columns))
			if cur.FallbackTriggered {
				summary = fmt.Sprintf("布局校验未通过（%s），已自动回退至默认三栏。", cur.ValidationError)
			}
			return map[string]any{
				"ok":      true,
				"summary": summary,
				"data":    map[string]any{"layout": cur, "fallback_triggered": cur.FallbackTriggered, "validation_error": cur.ValidationError, "undo_depth": undoDepth},
			}, nil
		case "auto_adapt":
			if en, ok := asBool(args["enabled"]); ok {
				b.autoDriveLayout = en
			} else {
				b.autoDriveLayout = !b.autoDriveLayout
			}
			resolvedID := b.drivingPreset
			if b.autoDriveLayout && b.state.Gear == "P" && b.state.SpeedKmh <= 1.0 {
				resolvedID = "parked_lounge"
			}
			resolved, ok := layoutPreset(resolvedID)
			if !ok {
				resolved = defaultThreeColLayout()
			}
			autoAdapt := b.autoDriveLayout
			b.mu.Unlock()
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("驾驶态自适应布局=%v（当前推荐：%s）。", autoAdapt, resolved.PresetID),
				"data":    map[string]any{"auto_drive_layout": autoAdapt, "resolved_layout": resolved},
			}, nil
		case "set_wallpaper":
			mode := strings.ToLower(strings.TrimSpace(toString(args["wallpaper_mode"], "")))
			if mode == "" || !isValidWallpaperMode(mode) {
				b.mu.Unlock()
				return nil, fmt.Errorf("invalid wallpaper_mode %q (allowed: live_ocean, live_starlight, live_rain_neon, live_dawn, video, mirage:<id>)", mode)
			}
			b.wallpaperMode = mode
			b.layout.Theme.WallpaperMode = mode
			cur := cloneLayout(b.layout)
			b.mu.Unlock()
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("已切换座舱动态壁纸为：%s。", mode),
				"data":    map[string]any{"wallpaper_mode": mode, "layout": cur},
			}, nil
		case "undo":
			if len(b.layoutUndo) == 0 {
				cur := cloneLayout(b.layout)
				b.mu.Unlock()
				return map[string]any{
					"ok":      false,
					"summary": "暂无可撤销的座舱布局记录。",
					"data":    map[string]any{"layout": cur, "undo_depth": 0},
				}, nil
			}
			lastIdx := len(b.layoutUndo) - 1
			b.layout = b.layoutUndo[lastIdx]
			b.layoutUndo = b.layoutUndo[:lastIdx]
			cur := cloneLayout(b.layout)
			undoDepth := len(b.layoutUndo)
			b.mu.Unlock()
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("已撤销并恢复上一步座舱布局：%s（剩余 %d 步可撤销）。", cur.PresetID, undoDepth),
				"data":    map[string]any{"layout": cur, "undo_depth": undoDepth},
			}, nil
		case "reset":
			pushUndoLocked(b.layout)
			b.layout = defaultThreeColLayout()
			b.drivingPreset = "default_three_col"
			cur := cloneLayout(b.layout)
			undoDepth := len(b.layoutUndo)
			b.mu.Unlock()
			return map[string]any{
				"ok":      true,
				"summary": "已恢复默认三栏座舱布局（default_three_col）。",
				"data":    map[string]any{"layout": cur, "undo_depth": undoDepth},
			}, nil
		default:
			b.mu.Unlock()
			return nil, fmt.Errorf("unsupported cockpit_layout_compose action %q", action)
		}

	case "whale_persona_voice":
		action := strings.ToLower(strings.TrimSpace(toString(args["action"], "status")))
		b.mu.Lock()
		switch action {
		case "status", "get_wake_config":
			// read-only
		case "set_persona":
			if en, ok := asBool(args["enabled"]); ok {
				b.whale.PersonaEnabled = en
			} else {
				b.whale.PersonaEnabled = !b.whale.PersonaEnabled
			}
			if b.whale.PersonaEnabled {
				b.whale.Emotion = "happy"
				b.whale.LastBubble = "主人，大肥鱼回来啦～不对，我才不胖！"
			} else {
				b.whale.Emotion = "neutral"
				b.whale.LastBubble = "已切换为专业车载助手模式。"
			}
		case "set_emotion":
			em := strings.ToLower(strings.TrimSpace(toString(args["emotion"], "smile")))
			if !allowedWhaleEmotions[em] {
				b.mu.Unlock()
				return nil, fmt.Errorf("unsupported whale emotion %q", em)
			}
			b.whale.Emotion = em
			if em == "shy_tsundere" {
				b.whale.LastBubble = "呜哇！别戳大肥鱼啦…不对，我才不胖！"
			}
		case "voice_mode":
			mode := strings.ToLower(strings.TrimSpace(toString(args["mode"], "hybrid")))
			if mode != "hybrid" && mode != "realtime_ws" {
				b.mu.Unlock()
				return nil, fmt.Errorf("unsupported voice mode %q (expected hybrid or realtime_ws)", mode)
			}
			b.whale.VoiceMode = mode
		case "stop_speech":
			b.whale.Speaking = false
			b.whale.LastBubble = "好哒，先安静啦～"
		case "set_wake_word":
			if rawWW, ok := args["wake_word"].(string); ok && strings.TrimSpace(rawWW) != "" {
				b.whale.WakeWord = normalizeWakeWordCSV(rawWW)
			}
			if en, ok := asBool(args["wake_enabled"]); ok {
				b.whale.WakeEnabled = en
			}
			if sec, ok := asNum(args["continuous_dialog_sec"]); ok {
				b.whale.ContinuousDialogSec = clampInt(int(math.Round(sec)), 5, 60)
			}
			if nq, ok := asBool(args["nowake_quick"]); ok {
				b.whale.NoWakeQuick = nq
			}
			b.whale.LastBubble = fmt.Sprintf("唤醒词已更新为「%s」～", b.whale.WakeWord)
		default:
			b.mu.Unlock()
			return nil, fmt.Errorf("unsupported whale_persona_voice action %q", action)
		}
		ws := b.whale
		b.mu.Unlock()
		return map[string]any{
			"ok":      true,
			"summary": fmt.Sprintf("鲸鱼娘人设=%v，唤醒词=%s（启用=%v），表情=%s，语音模式=%s，连续对话=%ds。", ws.PersonaEnabled, ws.WakeWord, ws.WakeEnabled, ws.Emotion, ws.VoiceMode, ws.ContinuousDialogSec),
			"data":    ws,
		}, nil

	case "byd_xiaodi_cabin_system":
		action := strings.ToLower(strings.TrimSpace(toString(args["action"], "")))
		b.mu.Lock()
		defer b.mu.Unlock()
		switch action {
		case "ambient_light":
			if on, ok := asBool(args["on"]); ok {
				b.state.AmbientLightOn = on
			}
			if br, ok := asNum(args["brightness"]); ok {
				b.state.AmbientLightBrightness = clampInt(int(math.Round(br)), 0, 100)
			}
			if col := strings.TrimSpace(toString(args["color"], "")); col != "" {
				b.state.AmbientLightColor = col
			}
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{
				"ok":      true,
				"summary": fmt.Sprintf("氛围灯已更新：开启=%v，颜色=%s，亮度=%d%%。", b.state.AmbientLightOn, b.state.AmbientLightColor, b.state.AmbientLightBrightness),
				"data":    map[string]any{"ambient_light_on": b.state.AmbientLightOn, "ambient_light_color": b.state.AmbientLightColor, "ambient_light_brightness": b.state.AmbientLightBrightness},
			}, nil
		case "cabin_light":
			on := true
			if v, ok := asBool(args["on"]); ok {
				on = v
			}
			b.state.CabinLightOn = on
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": fmt.Sprintf("车内阅读灯已%s。", onOffLabel(on)), "data": map[string]any{"cabin_light_on": on}}, nil
		case "trunk_open":
			b.state.TrunkOpen = true
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": "后备箱已打开（仿真）。", "data": map[string]any{"trunk_open": true}}, nil
		case "trunk_close":
			b.state.TrunkOpen = false
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": "后备箱已关闭（仿真）。", "data": map[string]any{"trunk_open": false}}, nil
		case "mirror_fold":
			b.state.MirrorsFolded = true
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": "外后视镜已折叠（仿真）。", "data": map[string]any{"mirrors_folded": true}}, nil
		case "mirror_unfold":
			b.state.MirrorsFolded = false
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": "外后视镜已展开（仿真）。", "data": map[string]any{"mirrors_folded": false}}, nil
		case "screen_brightness":
			br := clampInt(int(math.Round(toFloat(args["brightness"], 75))), 5, 100)
			b.state.ScreenBrightnessPct = br
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": fmt.Sprintf("屏幕亮度已调至 %d%%。", br), "data": map[string]any{"screen_brightness_pct": br}}, nil
		case "screen_rotate":
			orient := strings.ToLower(strings.TrimSpace(toString(args["orientation"], "toggle")))
			if orient == "toggle" {
				if b.state.ScreenOrientation == "landscape" {
					orient = "portrait"
				} else {
					orient = "landscape"
				}
			} else if orient != "landscape" && orient != "portrait" {
				return nil, fmt.Errorf("invalid orientation %q", orient)
			}
			b.state.ScreenOrientation = orient
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": fmt.Sprintf("DiLink 旋转屏已切换至：%s。", orient), "data": map[string]any{"screen_orientation": orient}}, nil
		case "screen_off":
			b.state.ScreenOn = false
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": "屏幕已进入息屏保护（仿真）。", "data": map[string]any{"screen_on": false}}, nil
		case "screen_on":
			b.state.ScreenOn = true
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": "屏幕已点亮（仿真）。", "data": map[string]any{"screen_on": true}}, nil
		case "dashcam_photo":
			return map[string]any{"ok": true, "summary": "已触发原车行车记录仪抓拍（仿真）。", "data": map[string]any{"mode": "photo", "simulated": true}}, nil
		case "dashcam_lock":
			return map[string]any{"ok": true, "summary": "已触发行车记录仪紧急录影锁存（仿真）。", "data": map[string]any{"mode": "lock_video", "simulated": true}}, nil
		case "open_radio":
			b.state.ActiveApp = "com.byd.radio"
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": "已打开车载收音机（仿真）。", "data": map[string]any{"active_app": b.state.ActiveApp}}, nil
		case "dial_phone":
			phone := strings.TrimSpace(toString(args["phone_number"], ""))
			contact := strings.TrimSpace(toString(args["contact_name"], ""))
			target := phone
			if target == "" {
				target = contact
			}
			return map[string]any{"ok": true, "summary": fmt.Sprintf("已准备拨号界面（ACTION_DIAL，不会静默呼出）：%s。", target), "data": map[string]any{"intent": "ACTION_DIAL", "target": target}}, nil
		case "set_volume":
			vol := clampInt(int(math.Round(toFloat(args["volume_pct"], float64(b.state.VolumePct)))), 0, 100)
			b.state.VolumePct = vol
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": fmt.Sprintf("媒体音量已调至 %d%%。", vol), "data": map[string]any{"volume_pct": vol}}, nil
		case "go_home":
			b.state.ActiveApp = "com.stradaos.launcher"
			b.state.UpdatedAt = time.Now().UTC()
			return map[string]any{"ok": true, "summary": "已返回 HanSpace 桌面（仿真）。", "data": map[string]any{"active_app": b.state.ActiveApp}}, nil
		case "handoff_xiaodi":
			return map[string]any{"ok": true, "summary": "已请求转交比亚迪原厂小迪语音助手（com.byd.autovoice，仿真）。", "data": map[string]any{"handoff": true, "pkg": "com.byd.autovoice"}}, nil
		default:
			return nil, fmt.Errorf("unsupported byd_xiaodi_cabin_system action %q", action)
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
	mux.HandleFunc("GET /dsh-go/v1/views/byd.han.dmi/layout", b.handleLayoutView)
	mux.HandleFunc("POST /dsh-go/v1/invoke", b.handleInvoke)
	mux.HandleFunc("GET /api/dsh/v1/sessions", b.handleSessions)
	mux.HandleFunc("POST /api/dsh/v1/prompt", b.handlePrompt)
	mux.HandleFunc("POST /api/dsh/v1/memory/recall", b.handleMemoryRecall)
	mux.HandleFunc("POST /api/dsh/v1/memory/capture", b.handleMemoryCapture)
	mux.HandleFunc("POST /api/dsh/v1/proactive/evaluate", b.handleProactiveEvaluate)
	mux.HandleFunc("POST /api/dsh/v1/proactive/feedback", b.handleProactiveFeedback)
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
		"protocol": "dsh-go/v1",
		"plugin":   "byd.han.dmi",
		"version":  "1.4.0",
		"mode":     b.Mode(),
		"trim":     b.State().Trim,
		"provider": provider,
		"model":    model,
		"families": []string{"native-plugins", "mcp", "sessions", "memory", "proactive"},
		"capabilities": map[string]bool{
			"prompt":       true,
			"memory":       true,
			"proactive":    true,
			"mcp_callback": true,
		},
		"endpoints": map[string]string{
			"prompt":             "/api/dsh/v1/prompt",
			"sessions":           "/api/dsh/v1/sessions",
			"memory_recall":      "/api/dsh/v1/memory/recall",
			"memory_capture":     "/api/dsh/v1/memory/capture",
			"proactive_evaluate": "/api/dsh/v1/proactive/evaluate",
			"proactive_feedback": "/api/dsh/v1/proactive/feedback",
			"mcp":                "/mcp",
		},
		"toolsCount":   len(b.tools),
		"tools":        toolList,
		"authRequired": b.authToken != "",
	})
}

func (b *Bridge) handleMemoryRecall(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Query    string         `json:"query"`
		Source   string         `json:"source"`
		MaxBytes int            `json:"max_bytes"`
		Vehicle  map[string]any `json:"vehicle_context"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(&req); err != nil && !errors.Is(err, io.EOF) {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "invalid JSON body"})
		return
	}
	maxBytes := req.MaxBytes
	if maxBytes <= 0 {
		maxBytes = 1500
	}
	q := strings.ToLower(strings.TrimSpace(req.Query))

	b.mu.RLock()
	items := make([]MemoryItem, len(b.memories))
	copy(items, b.memories)
	b.mu.RUnlock()

	selected := make([]MemoryItem, 0, len(items))
	for i := len(items) - 1; i >= 0; i-- {
		it := items[i]
		if q == "" || strings.Contains(strings.ToLower(it.Text), q) || strings.Contains(strings.ToLower(it.Tag), q) {
			selected = append(selected, it)
		}
	}
	if len(selected) == 0 && len(items) > 0 {
		// Fall back to most recent 5 memories when query has no literal keyword overlap.
		for i := len(items) - 1; i >= 0 && len(selected) < 5; i-- {
			selected = append(selected, items[i])
		}
	}

	var sb strings.Builder
	bounded := make([]MemoryItem, 0, len(selected))
	for _, it := range selected {
		line := fmt.Sprintf("- [%s] %s\n", it.Tag, it.Text)
		if sb.Len()+len(line) > maxBytes {
			break
		}
		sb.WriteString(line)
		bounded = append(bounded, it)
	}
	summary := strings.TrimSpace(sb.String())
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":              true,
		"memories":        bounded,
		"summary":         summary,
		"profile_summary": summary,
	})
}

func isDurableMemoryTag(tag string) bool {
	switch strings.ToLower(strings.TrimSpace(tag)) {
	case "user", "preference", "place", "fact":
		return true
	default:
		return false
	}
}

func (b *Bridge) handleMemoryCapture(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Action    string `json:"action"`
		Channel   string `json:"channel"`
		Source    string `json:"source"`
		Tag       string `json:"tag"`
		Type      string `json:"type"`
		Text      string `json:"text"`
		Keyword   string `json:"keyword"`
		UserText  string `json:"user_text"`
		Assistant string `json:"assistant_text"`
		Memory    *struct {
			ID   string `json:"id"`
			Type string `json:"type"`
			Tag  string `json:"tag"`
			Text string `json:"text"`
		} `json:"memory"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "invalid JSON body"})
		return
	}

	if strings.EqualFold(strings.TrimSpace(req.Action), "forget") {
		kw := strings.ToLower(strings.TrimSpace(req.Keyword))
		if kw == "" {
			kw = strings.ToLower(strings.TrimSpace(req.Text))
		}
		removed := 0
		b.mu.Lock()
		if kw != "" {
			kept := make([]MemoryItem, 0, len(b.memories))
			for _, it := range b.memories {
				if strings.Contains(strings.ToLower(it.Text), kw) || strings.Contains(strings.ToLower(it.Tag), kw) {
					removed++
				} else {
					kept = append(kept, it)
				}
			}
			b.memories = kept
		}
		total := len(b.memories)
		b.mu.Unlock()
		writeJSON(w, http.StatusOK, map[string]any{"ok": true, "removed": removed, "total": total})
		return
	}

	explicit := req.Memory != nil || strings.TrimSpace(req.Text) != ""
	text := strings.TrimSpace(req.Text)
	tag := strings.TrimSpace(req.Tag)
	if tag == "" {
		tag = strings.TrimSpace(req.Type)
	}
	if req.Memory != nil {
		if text == "" {
			text = strings.TrimSpace(req.Memory.Text)
		}
		if tag == "" {
			tag = strings.TrimSpace(req.Memory.Type)
		}
		if tag == "" {
			tag = strings.TrimSpace(req.Memory.Tag)
		}
	}
	if text == "" {
		u := strings.TrimSpace(req.UserText)
		a := strings.TrimSpace(req.Assistant)
		if u != "" && a != "" {
			text = fmt.Sprintf("用户：%s | 回复：%s", u, a)
		} else if u != "" {
			text = u
		} else if a != "" {
			text = a
		}
	}
	text = strings.TrimSpace(b.scrubber.Scrub(text))
	if text == "" {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "empty memory payload"})
		return
	}
	if len([]rune(text)) > 240 {
		text = string([]rune(text)[:240])
	}
	durable := explicit || isDurableMemoryTag(tag)
	if tag == "" {
		if durable {
			tag = "fact"
		} else {
			tag = strings.TrimSpace(req.Channel)
			if tag == "" {
				tag = "turn"
			}
		}
	}
	nowMs := time.Now().UTC().UnixMilli()
	seq := b.memSeq.Add(1)
	item := MemoryItem{
		ID:        fmt.Sprintf("mem_%d_%d", nowMs, seq),
		Tag:       tag,
		Text:      text,
		Source:    toString(req.Source, "byd-han-dmi"),
		UpdatedMs: nowMs,
	}

	b.mu.Lock()
	var total int
	if durable {
		b.memories = append(b.memories, item)
		if len(b.memories) > 100 {
			b.memories = append([]MemoryItem(nil), b.memories[len(b.memories)-100:]...)
		}
		total = len(b.memories)
	} else {
		// Keep raw chat turn captures in a separate ring buffer so they never evict/pollute durable memories.
		b.turnCaptures = append(b.turnCaptures, item)
		if len(b.turnCaptures) > 100 {
			b.turnCaptures = append([]MemoryItem(nil), b.turnCaptures[len(b.turnCaptures)-100:]...)
		}
		total = len(b.memories)
	}
	b.mu.Unlock()

	writeJSON(w, http.StatusOK, map[string]any{
		"ok":      true,
		"durable": durable,
		"item":    item,
		"total":   total,
	})
}

func (b *Bridge) handleProactiveEvaluate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		EventType      string         `json:"event_type"`
		Source         string         `json:"source"`
		CarBridgeURL   string         `json:"car_bridge_url"`
		VehicleContext map[string]any `json:"vehicle_context"`
		VehicleState   map[string]any `json:"vehicle_state"`
		Extra          map[string]any `json:"extra"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "invalid JSON body"})
		return
	}
	vstate := req.VehicleContext
	if len(vstate) == 0 {
		vstate = req.VehicleState
	}
	ev := strings.ToLower(strings.TrimSpace(req.EventType))
	nowMs := time.Now().UTC().UnixMilli()
	suggestions := []map[string]any{}

	switch ev {
	case "low_energy":
		soc := int(toFloat(vstate["soc_pct"], toFloat(req.Extra["soc_pct"], 0)))
		suggestions = append(suggestions, map[string]any{
			"id":            fmt.Sprintf("pa_low_energy_%d", nowMs),
			"category":      "low_energy",
			"title":         "低电保电建议",
			"body":          fmt.Sprintf("检测到电量偏低（%d%%），建议切换 HEV 混动保电 50%%。", soc),
			"priority":      "high",
			"speak":         true,
			"ttl_sec":       240,
			"created_at_ms": nowMs,
			"action": map[string]any{
				"label": "切 HEV 保电",
				"tool":  "byd_control_driving_features",
				"args":  map[string]any{"drive_mode": "HEV", "soc_target": 50},
			},
		})
	case "gear_transition":
		tr := strings.ToLower(toString(req.Extra["transition"], ""))
		if tr == "departure" {
			suggestions = append(suggestions, map[string]any{
				"id":            fmt.Sprintf("pa_depart_%d", nowMs),
				"category":      "gear_transition",
				"title":         "出发通勤建议",
				"body":          "已挂入 D 挡，是否开启绿净净化并切至高效通勤空调设置？",
				"priority":      "normal",
				"speak":         false,
				"ttl_sec":       120,
				"created_at_ms": nowMs,
				"action": map[string]any{
					"label": "一键通勤",
					"tool":  "dshgo_scene_macro",
					"args":  map[string]any{"scene": "commute"},
				},
			})
		} else if tr == "arrival" {
			suggestions = append(suggestions, map[string]any{
				"id":            fmt.Sprintf("pa_arrive_%d", nowMs),
				"category":      "gear_transition",
				"title":         "到达驻车建议",
				"body":          "已挂入 P 挡停稳，可一键开启驻车哨兵守卫或查看本次行程能耗。",
				"priority":      "normal",
				"speak":         false,
				"ttl_sec":       120,
				"created_at_ms": nowMs,
				"action": map[string]any{
					"label": "开启哨兵",
					"tool":  "byd_sentry_guardian",
					"args":  map[string]any{"action": "arm"},
				},
			})
		}
	case "api_balance_low":
		provider := b.scrubber.Scrub(toString(req.Extra["provider"], "API 账户"))
		suggestions = append(suggestions, map[string]any{
			"id":            fmt.Sprintf("pa_balance_%d", nowMs),
			"category":      "api_balance_low",
			"title":         "API 余额提醒",
			"body":          fmt.Sprintf("%s 余额偏低，请尽快前往服务商后台充值以免影响实时语音。", provider),
			"priority":      "high",
			"speak":         true,
			"ttl_sec":       300,
			"created_at_ms": nowMs,
		})
	case "cabin_boot":
		b.mu.RLock()
		memCount := len(b.memories)
		b.mu.RUnlock()
		if memCount > 0 {
			suggestions = append(suggestions, map[string]any{
				"id":            fmt.Sprintf("pa_boot_%d", nowMs),
				"category":      "cabin_boot",
				"title":         "大肥鱼已就绪",
				"body":          fmt.Sprintf("已同步 %d 条长期记忆，可随时语音控车或查看今日行程。", memCount),
				"priority":      "normal",
				"speak":         false,
				"ttl_sec":       90,
				"created_at_ms": nowMs,
			})
		}
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"ok":          true,
		"event_type":  ev,
		"suggestions": suggestions,
	})
}

func (b *Bridge) handleProactiveFeedback(w http.ResponseWriter, r *http.Request) {
	var req struct {
		SuggestionID string `json:"suggestion_id"`
		Outcome      string `json:"outcome"`
		Source       string `json:"source"`
		TimestampMs  int64  `json:"timestamp_ms"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "invalid JSON body"})
		return
	}
	if strings.TrimSpace(req.SuggestionID) == "" {
		writeJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": "suggestion_id is required"})
		return
	}
	ts := req.TimestampMs
	if ts <= 0 {
		ts = time.Now().UTC().UnixMilli()
	}
	item := ProactiveFeedbackItem{
		SuggestionID: strings.TrimSpace(req.SuggestionID),
		Outcome:      toString(req.Outcome, "dismissed"),
		Source:       toString(req.Source, "byd-han-dmi"),
		TimestampMs:  ts,
	}
	b.mu.Lock()
	b.proactiveFeedback = append(b.proactiveFeedback, item)
	if len(b.proactiveFeedback) > 100 {
		b.proactiveFeedback = append([]ProactiveFeedbackItem(nil), b.proactiveFeedback[len(b.proactiveFeedback)-100:]...)
	}
	total := len(b.proactiveFeedback)
	b.mu.Unlock()

	writeJSON(w, http.StatusOK, map[string]any{
		"ok":       true,
		"recorded": item,
		"total":    total,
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
			{
				"id":       "byd.han.dmi/layout",
				"title":    "HanSpace 动态布局与鲸鱼娘",
				"endpoint": "/dsh-go/v1/views/byd.han.dmi/layout",
			},
		},
		"actions": []map[string]any{
			{"id": "scene.cool", "label": "极速降温", "tool": "dshgo_scene_macro", "args": map[string]any{"scene": "cool"}},
			{"id": "scene.warm", "label": "冬季暖车", "tool": "dshgo_scene_macro", "args": map[string]any{"scene": "warm"}},
			{"id": "scene.ventilate", "label": "微开换气", "tool": "dshgo_scene_macro", "args": map[string]any{"scene": "ventilate"}},
			{"id": "scene.commute", "label": "通勤纯电", "tool": "dshgo_scene_macro", "args": map[string]any{"scene": "commute"}},
			{"id": "vehicle.status", "label": "刷新状态", "tool": "byd_query_vehicle_status", "args": map[string]any{"scope": "all"}},
			{"id": "layout_reset", "label": "恢复三栏", "tool": "cockpit_layout_compose", "args": map[string]any{"action": "reset"}},
			{"id": "layout_nav_focus", "label": "导航优先", "tool": "cockpit_layout_compose", "args": map[string]any{"action": "preset", "preset_id": "nav_focus"}},
			{"id": "layout_ev_geek", "label": "极客三电", "tool": "cockpit_layout_compose", "args": map[string]any{"action": "preset", "preset_id": "ev_geek"}},
			{"id": "toggle_whale_persona", "label": "切换鲸鱼娘人设", "tool": "whale_persona_voice", "args": map[string]any{"action": "set_persona"}},
		},
	})
}

func (b *Bridge) handleLayoutView(w http.ResponseWriter, r *http.Request) {
	layoutRes, _, err := b.ExecuteToolGated(r.Context(), "cockpit_layout_compose", map[string]any{"action": "get"})
	if err != nil {
		writeJSON(w, http.StatusBadGateway, map[string]any{"ok": false, "error": b.scrubber.Scrub(err.Error())})
		return
	}
	whaleRes, _, wErr := b.ExecuteToolGated(r.Context(), "whale_persona_voice", map[string]any{"action": "status"})
	if wErr != nil {
		whaleRes = map[string]any{}
	}
	lData, _ := layoutRes["data"].(map[string]any)
	wData := whaleRes["data"]
	presetID := "default_three_col"
	colCount := 3
	accent := "#38BDF8"
	if spec, ok := lData["layout"].(CockpitLayoutSpec); ok {
		presetID = spec.PresetID
		colCount = len(spec.Columns)
		accent = spec.Theme.AccentHex
	} else if specMap, ok := lData["layout"].(map[string]any); ok {
		presetID = toString(specMap["preset_id"], presetID)
		if cols, ok := specMap["columns"].([]any); ok {
			colCount = len(cols)
		}
		if theme, ok := specMap["theme"].(map[string]any); ok {
			accent = toString(theme["accent_hex"], accent)
		}
	}
	undoDepth := int(toFloat(lData["undo_depth"], 0))
	persona := "专业模式"
	emotion := "neutral"
	voiceMode := "hybrid"
	if ws, ok := wData.(WhaleState); ok {
		if ws.PersonaEnabled {
			persona = "鲸鱼娘（大肥鱼）"
		}
		emotion = ws.Emotion
		voiceMode = ws.VoiceMode
	} else if wMap, ok := whaleRes["data"].(map[string]any); ok {
		if en, _ := asBool(wMap["persona_enabled"]); en {
			persona = "鲸鱼娘（大肥鱼）"
		}
		emotion = toString(wMap["emotion"], emotion)
		voiceMode = toString(wMap["voice_mode"], voiceMode)
	}
	view := map[string]any{
		"schemaVersion": "1",
		"viewId":        "byd.han.dmi/layout",
		"title":         "HanSpace 动态布局与鲸鱼娘",
		"updatedAt":     time.Now().UTC().Format(time.RFC3339),
		"root": map[string]any{
			"type": "stack",
			"children": []map[string]any{
				{
					"type": "row",
					"children": []map[string]any{
						{"type": "metric", "label": "当前预设", "value": presetID, "sub": fmt.Sprintf("%d 栏", colCount)},
						{"type": "metric", "label": "可撤销步数", "value": fmt.Sprintf("%d / %d", undoDepth, maxLayoutUndoSteps), "sub": "回退安全网"},
						{"type": "metric", "label": "人设模式", "value": persona, "sub": emotion},
						{"type": "metric", "label": "语音通道", "value": voiceMode, "sub": "barge-in"},
					},
				},
				{
					"type": "keyValue",
					"rows": []map[string]any{
						{"key": "主题强调色", "value": accent},
						{"key": "自由编排限速", "value": "≤ 40 km/h（预设/撤销不限速）"},
						{"key": "可用预设", "value": strings.Join(layoutPresetOrder, ", ")},
						{"key": "当前人设状态", "value": toString(whaleRes["summary"], "就绪")},
					},
				},
				{
					"type": "actions",
					"items": []map[string]any{
						{"id": "layout_reset", "label": "恢复三栏", "tool": "cockpit_layout_compose", "args": map[string]any{"action": "reset"}},
						{"id": "layout_nav_focus", "label": "导航优先", "tool": "cockpit_layout_compose", "args": map[string]any{"action": "preset", "preset_id": "nav_focus"}},
						{"id": "layout_ev_geek", "label": "极客三电", "tool": "cockpit_layout_compose", "args": map[string]any{"action": "preset", "preset_id": "ev_geek"}},
						{"id": "toggle_whale_persona", "label": "切换鲸鱼娘", "tool": "whale_persona_voice", "args": map[string]any{"action": "set_persona"}},
					},
				},
			},
		},
	}
	writeJSON(w, http.StatusOK, view)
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
		case "layout_reset":
			tool, args = "cockpit_layout_compose", map[string]any{"action": "reset"}
		case "layout_nav_focus":
			tool, args = "cockpit_layout_compose", map[string]any{"action": "preset", "preset_id": "nav_focus"}
		case "layout_ev_geek":
			tool, args = "cockpit_layout_compose", map[string]any{"action": "preset", "preset_id": "ev_geek"}
		case "toggle_whale_persona":
			tool, args = "whale_persona_voice", map[string]any{"action": "set_persona"}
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
				"serverInfo":      map[string]any{"name": "dshgo-car-agent", "version": "1.3.0"},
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
		{Name: "cockpit_layout_compose", Description: "HanSpace 2.1 座舱动态布局编排（6 预设含 parked_lounge、11 组件含 spacer、驾驶态自适应、动态壁纸、5 步撤销；compose 限速 ≤40 km/h）", Parameters: obj(map[string]any{"action": map[string]any{"type": "string", "enum": []string{"get", "list_presets", "preset", "compose", "auto_adapt", "set_wallpaper", "undo", "reset"}}, "preset_id": map[string]any{"type": "string", "enum": []string{"default_three_col", "nav_focus", "pilot_companion", "music_theater", "ev_geek", "parked_lounge"}}, "enabled": map[string]any{"type": "boolean"}, "wallpaper_mode": map[string]any{"type": "string"}, "floating_cards": map[string]any{"type": "boolean"}, "layout": map[string]any{"type": "object"}, "left_weight": map[string]any{"type": "number"}, "center_weight": map[string]any{"type": "number"}, "right_weight": map[string]any{"type": "number"}, "left_widget": map[string]any{"type": "string"}, "center_widget": map[string]any{"type": "string"}, "right_widget": map[string]any{"type": "string"}, "accent_hex": map[string]any{"type": "string"}, "glass_alpha": map[string]any{"type": "number"}, "corner_radius_dp": map[string]any{"type": "integer"}})},
		{Name: "whale_persona_voice", Description: "DeepSeek 鲸鱼娘（大肥鱼）人设开关、表情状态、自定义唤醒词（默认 你好大肥鱼）、语音通道（hybrid/realtime_ws）与打断停止播报", Parameters: obj(map[string]any{"action": map[string]any{"type": "string", "enum": []string{"status", "set_persona", "set_emotion", "voice_mode", "stop_speech", "set_wake_word", "get_wake_config"}}, "enabled": map[string]any{"type": "boolean"}, "emotion": map[string]any{"type": "string", "enum": []string{"neutral", "smile", "happy", "shy_tsundere", "thinking_up", "surprised", "sleepy", "alert"}}, "mode": map[string]any{"type": "string", "enum": []string{"hybrid", "realtime_ws"}}, "wake_word": map[string]any{"type": "string"}, "wake_enabled": map[string]any{"type": "boolean"}, "continuous_dialog_sec": map[string]any{"type": "integer", "minimum": 5, "maximum": 60}, "nowake_quick": map[string]any{"type": "boolean"}})},
		{Name: "byd_xiaodi_cabin_system", Description: "比亚迪原厂小迪对等车控与系统控制（氛围灯/阅读灯/后备箱/后视镜/屏幕亮度旋转息屏亮屏/行车记录仪/收音机/拨号/精确音量/转交小迪）；trunk_open/trunk_close 为高风险（≤3km/h+审批），mirror_fold/mirror_unfold 限速 ≤10km/h", Parameters: obj(map[string]any{"action": map[string]any{"type": "string", "enum": []string{"ambient_light", "cabin_light", "trunk_open", "trunk_close", "mirror_fold", "mirror_unfold", "screen_brightness", "screen_rotate", "screen_off", "screen_on", "dashcam_photo", "dashcam_lock", "open_radio", "dial_phone", "set_volume", "go_home", "handoff_xiaodi"}}, "on": map[string]any{"type": "boolean"}, "brightness": map[string]any{"type": "integer", "minimum": 0, "maximum": 100}, "color": map[string]any{"type": "string"}, "orientation": map[string]any{"type": "string", "enum": []string{"landscape", "portrait", "toggle"}}, "volume_pct": map[string]any{"type": "integer", "minimum": 0, "maximum": 100}, "phone_number": map[string]any{"type": "string"}, "contact_name": map[string]any{"type": "string"}}, "action")},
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

func onOffLabel(on bool) string {
	if on {
		return "开启"
	}
	return "关闭"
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
