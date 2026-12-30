package harness

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
)

// ProviderPreset defines default endpoint and model settings for China LLM providers.
type ProviderPreset struct {
	Name         string
	BaseURL      string
	DefaultModel string
}

// ProviderPresets enumerates supported DeepSeek and China OpenAI-compatible providers.
var ProviderPresets = map[string]ProviderPreset{
	"deepseek": {
		Name:         "deepseek",
		BaseURL:      "https://api.deepseek.com",
		DefaultModel: "deepseek-chat",
	},
	"volcengine": {
		Name:         "volcengine",
		BaseURL:      "https://ark.cn-beijing.volces.com/api/v3",
		DefaultModel: "doubao-1-5-pro-32k-250115",
	},
	"qwen": {
		Name:         "qwen",
		BaseURL:      "https://dashscope.aliyuncs.com/compatible-mode/v1",
		DefaultModel: "qwen-plus",
	},
	"zhipu": {
		Name:         "zhipu",
		BaseURL:      "https://open.bigmodel.cn/api/paas/v4",
		DefaultModel: "glm-4-flash",
	},
	"moonshot": {
		Name:         "moonshot",
		BaseURL:      "https://api.moonshot.cn/v1",
		DefaultModel: "moonshot-v1-8k",
	},
	"siliconflow": {
		Name:         "siliconflow",
		BaseURL:      "https://api.siliconflow.cn/v1",
		DefaultModel: "deepseek-ai/DeepSeek-V3",
	},
	"offline": {
		Name:         "offline",
		BaseURL:      "",
		DefaultModel: "dshgo-offline-cn-v1",
	},
}

// Usage tracks token usage returned by a provider.
type Usage struct {
	PromptTokens     int `json:"prompt_tokens"`
	CompletionTokens int `json:"completion_tokens"`
	TotalTokens      int `json:"total_tokens"`
}

// ToolSpec defines an OpenAI-compatible function tool schema.
type ToolSpec struct {
	Name        string         `json:"name"`
	Description string         `json:"description"`
	Parameters  map[string]any `json:"parameters"`
}

// ProviderConfig configures an LLM provider instance.
type ProviderConfig struct {
	Name            string
	BaseURL         string
	Model           string
	APIKey          string
	HTTPClient      *http.Client
	MaxOutputTokens int
	Scrubber        *SecretScrubber
}

// CompletionRequest is passed to Provider.StreamComplete.
type CompletionRequest struct {
	Messages    []Message
	Tools       []ToolSpec
	MaxTokens   int
	Temperature float64
}

// CompletionResponse holds the assembled result of a streaming completion call.
type CompletionResponse struct {
	Text         string
	Reasoning    string
	ToolCalls    []ToolCall
	FinishReason string
	Usage        Usage
}

// StreamCallbacks receives incremental text and reasoning chunks while streaming.
type StreamCallbacks struct {
	OnText      func(delta string)
	OnReasoning func(delta string)
}

// Provider abstracts LLM completion with SSE streaming and tool calling.
type Provider interface {
	Name() string
	Model() string
	StreamComplete(ctx context.Context, req CompletionRequest, cb StreamCallbacks) (CompletionResponse, error)
}

// NewProvider resolves provider presets and falls back to OfflineProvider when no API key is set.
func NewProvider(cfg ProviderConfig) (Provider, error) {
	name := strings.ToLower(strings.TrimSpace(cfg.Name))
	if name == "" {
		if strings.TrimSpace(cfg.APIKey) != "" {
			name = "deepseek"
		} else {
			name = "offline"
		}
	}

	preset, ok := ProviderPresets[name]
	if !ok && strings.TrimSpace(cfg.BaseURL) == "" {
		return nil, fmt.Errorf("unsupported provider %q (expected deepseek, volcengine, qwen, zhipu, moonshot, siliconflow, or offline)", cfg.Name)
	}

	if name == "offline" || strings.TrimSpace(cfg.APIKey) == "" {
		model := strings.TrimSpace(cfg.Model)
		if model == "" {
			model = ProviderPresets["offline"].DefaultModel
		}
		return &OfflineProvider{model: model}, nil
	}

	baseURL := strings.TrimRight(strings.TrimSpace(cfg.BaseURL), "/")
	if baseURL == "" {
		baseURL = strings.TrimRight(preset.BaseURL, "/")
	}
	model := strings.TrimSpace(cfg.Model)
	if model == "" {
		model = preset.DefaultModel
	}
	client := cfg.HTTPClient
	if client == nil {
		client = &http.Client{Timeout: 90 * time.Second}
	}
	scrubber := cfg.Scrubber
	if scrubber == nil {
		scrubber = NewSecretScrubber()
	}
	scrubber.Register(cfg.APIKey)

	return &OpenAIProvider{
		name:            name,
		baseURL:         baseURL,
		model:           model,
		apiKey:          cfg.APIKey,
		client:          client,
		maxOutputTokens: cfg.MaxOutputTokens,
		scrubber:        scrubber,
	}, nil
}

// OpenAIProvider calls OpenAI-compatible /chat/completions endpoints with SSE streaming.
type OpenAIProvider struct {
	name            string
	baseURL         string
	model           string
	apiKey          string
	client          *http.Client
	maxOutputTokens int
	scrubber        *SecretScrubber
}

func (p *OpenAIProvider) Name() string  { return p.name }
func (p *OpenAIProvider) Model() string { return p.model }

type openAIChatRequest struct {
	Model       string          `json:"model"`
	Messages    []openAIMessage `json:"messages"`
	Tools       []openAITool    `json:"tools,omitempty"`
	Stream      bool            `json:"stream"`
	MaxTokens   int             `json:"max_tokens,omitempty"`
	Temperature float64         `json:"temperature,omitempty"`
}

type openAIMessage struct {
	Role       string           `json:"role"`
	Content    any              `json:"content,omitempty"`
	ToolCalls  []openAIToolCall `json:"tool_calls,omitempty"`
	ToolCallID string           `json:"tool_call_id,omitempty"`
	Name       string           `json:"name,omitempty"`
}

type openAITool struct {
	Type     string         `json:"type"`
	Function openAIFunction `json:"function"`
}

type openAIFunction struct {
	Name        string         `json:"name"`
	Description string         `json:"description,omitempty"`
	Parameters  map[string]any `json:"parameters,omitempty"`
}

type openAIToolCall struct {
	Index    *int           `json:"index,omitempty"`
	ID       string         `json:"id,omitempty"`
	Type     string         `json:"type,omitempty"`
	Function openAIFuncCall `json:"function"`
}

type openAIFuncCall struct {
	Name      string `json:"name,omitempty"`
	Arguments string `json:"arguments,omitempty"`
}

type openAIStreamChunk struct {
	Choices []struct {
		Delta struct {
			Content          string           `json:"content"`
			ReasoningContent string           `json:"reasoning_content"`
			ToolCalls        []openAIToolCall `json:"tool_calls"`
		} `json:"delta"`
		Message struct {
			Content          string           `json:"content"`
			ReasoningContent string           `json:"reasoning_content"`
			ToolCalls        []openAIToolCall `json:"tool_calls"`
		} `json:"message"`
		FinishReason string `json:"finish_reason"`
	} `json:"choices"`
	Usage *Usage `json:"usage,omitempty"`
	Error *struct {
		Message string `json:"message"`
		Type    string `json:"type"`
	} `json:"error,omitempty"`
}

func (p *OpenAIProvider) StreamComplete(ctx context.Context, req CompletionRequest, cb StreamCallbacks) (CompletionResponse, error) {
	msgs := make([]openAIMessage, 0, len(req.Messages))
	for _, m := range req.Messages {
		om := openAIMessage{
			Role:       m.Role,
			ToolCallID: m.ToolCallID,
			Name:       m.Name,
		}
		if len(m.ToolCalls) > 0 {
			om.ToolCalls = make([]openAIToolCall, len(m.ToolCalls))
			for i, tc := range m.ToolCalls {
				om.ToolCalls[i] = openAIToolCall{
					ID:   tc.ID,
					Type: "function",
					Function: openAIFuncCall{
						Name:      tc.Name,
						Arguments: tc.Arguments,
					},
				}
			}
			if m.Content != "" {
				om.Content = m.Content
			}
		} else {
			om.Content = m.Content
		}
		msgs = append(msgs, om)
	}

	var tools []openAITool
	if len(req.Tools) > 0 {
		tools = make([]openAITool, len(req.Tools))
		for i, t := range req.Tools {
			tools[i] = openAITool{
				Type: "function",
				Function: openAIFunction{
					Name:        t.Name,
					Description: t.Description,
					Parameters:  t.Parameters,
				},
			}
		}
	}

	maxTokens := req.MaxTokens
	if maxTokens <= 0 {
		maxTokens = p.maxOutputTokens
	}
	payload := openAIChatRequest{
		Model:       p.model,
		Messages:    msgs,
		Tools:       tools,
		Stream:      true,
		MaxTokens:   maxTokens,
		Temperature: req.Temperature,
	}

	body, err := json.Marshal(payload)
	if err != nil {
		return CompletionResponse{}, fmt.Errorf("marshal completion request: %w", err)
	}

	endpoint := p.baseURL + "/chat/completions"
	httpReq, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return CompletionResponse{}, fmt.Errorf("build completion request: %w", err)
	}
	httpReq.Header.Set("Content-Type", "application/json")
	httpReq.Header.Set("Accept", "text/event-stream")
	httpReq.Header.Set("Authorization", "Bearer "+p.apiKey)

	resp, err := p.client.Do(httpReq)
	if err != nil {
		return CompletionResponse{}, fmt.Errorf("provider %s request failed: %s", p.name, p.scrubber.Scrub(err.Error()))
	}
	defer resp.Body.Close()

	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		snippet, _ := io.ReadAll(io.LimitReader(resp.Body, 2048))
		return CompletionResponse{}, fmt.Errorf("provider %s returned HTTP %d: %s", p.name, resp.StatusCode, p.scrubber.Scrub(strings.TrimSpace(string(snippet))))
	}

	ct := strings.ToLower(resp.Header.Get("Content-Type"))
	if strings.Contains(ct, "application/json") {
		return p.parseJSONResponse(resp.Body, cb)
	}
	return p.parseSSEResponse(resp.Body, cb)
}

func (p *OpenAIProvider) parseJSONResponse(r io.Reader, cb StreamCallbacks) (CompletionResponse, error) {
	var chunk openAIStreamChunk
	if err := json.NewDecoder(io.LimitReader(r, 4*1024*1024)).Decode(&chunk); err != nil {
		return CompletionResponse{}, fmt.Errorf("decode provider JSON response: %w", err)
	}
	if chunk.Error != nil {
		return CompletionResponse{}, fmt.Errorf("provider error: %s", p.scrubber.Scrub(chunk.Error.Message))
	}
	var out CompletionResponse
	if chunk.Usage != nil {
		out.Usage = *chunk.Usage
	}
	if len(chunk.Choices) == 0 {
		return out, errors.New("provider returned empty choices")
	}
	ch := chunk.Choices[0]
	out.FinishReason = ch.FinishReason
	if ch.Message.ReasoningContent != "" {
		out.Reasoning = ch.Message.ReasoningContent
		if cb.OnReasoning != nil {
			cb.OnReasoning(out.Reasoning)
		}
	}
	if ch.Message.Content != "" {
		out.Text = ch.Message.Content
		if cb.OnText != nil {
			cb.OnText(out.Text)
		}
	}
	for i, tc := range ch.Message.ToolCalls {
		id := tc.ID
		if id == "" {
			id = fmt.Sprintf("call_%d", i+1)
		}
		out.ToolCalls = append(out.ToolCalls, ToolCall{
			ID:        id,
			Name:      tc.Function.Name,
			Arguments: tc.Function.Arguments,
		})
	}
	return out, nil
}

func (p *OpenAIProvider) parseSSEResponse(r io.Reader, cb StreamCallbacks) (CompletionResponse, error) {
	var (
		textBuf      strings.Builder
		reasoningBuf strings.Builder
		finishReason string
		usage        Usage
		callsByIndex = make(map[int]*ToolCall)
		fallbackIdx  = 0
	)

	scanner := bufio.NewScanner(r)
	scanner.Buffer(make([]byte, 0, 64*1024), 1024*1024)

	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "" || strings.HasPrefix(line, ":") {
			continue
		}
		if !strings.HasPrefix(line, "data:") {
			continue
		}
		data := strings.TrimSpace(strings.TrimPrefix(line, "data:"))
		if data == "[DONE]" {
			break
		}
		var chunk openAIStreamChunk
		if err := json.Unmarshal([]byte(data), &chunk); err != nil {
			return CompletionResponse{}, fmt.Errorf("parse SSE chunk: %w", err)
		}
		if chunk.Error != nil {
			return CompletionResponse{}, fmt.Errorf("provider stream error: %s", p.scrubber.Scrub(chunk.Error.Message))
		}
		if chunk.Usage != nil {
			usage = *chunk.Usage
		}
		for _, ch := range chunk.Choices {
			if ch.FinishReason != "" {
				finishReason = ch.FinishReason
			}
			if ch.Delta.ReasoningContent != "" {
				reasoningBuf.WriteString(ch.Delta.ReasoningContent)
				if cb.OnReasoning != nil {
					cb.OnReasoning(ch.Delta.ReasoningContent)
				}
			}
			if ch.Delta.Content != "" {
				textBuf.WriteString(ch.Delta.Content)
				if cb.OnText != nil {
					cb.OnText(ch.Delta.Content)
				}
			}
			for _, tc := range ch.Delta.ToolCalls {
				idx := fallbackIdx
				if tc.Index != nil {
					idx = *tc.Index
				} else if tc.ID != "" {
					if _, exists := callsByIndex[idx]; exists {
						fallbackIdx++
						idx = fallbackIdx
					}
				}
				entry, ok := callsByIndex[idx]
				if !ok {
					entry = &ToolCall{}
					callsByIndex[idx] = entry
				}
				if tc.ID != "" {
					entry.ID = tc.ID
				}
				if tc.Function.Name != "" {
					entry.Name += tc.Function.Name
				}
				if tc.Function.Arguments != "" {
					entry.Arguments += tc.Function.Arguments
				}
			}
		}
	}
	if err := scanner.Err(); err != nil {
		return CompletionResponse{}, fmt.Errorf("read SSE stream: %s", p.scrubber.Scrub(err.Error()))
	}

	indices := make([]int, 0, len(callsByIndex))
	for idx := range callsByIndex {
		indices = append(indices, idx)
	}
	sort.Ints(indices)
	toolCalls := make([]ToolCall, 0, len(indices))
	for _, idx := range indices {
		tc := *callsByIndex[idx]
		if tc.ID == "" {
			tc.ID = fmt.Sprintf("call_%d", idx+1)
		}
		if strings.TrimSpace(tc.Arguments) == "" {
			tc.Arguments = "{}"
		}
		toolCalls = append(toolCalls, tc)
	}

	return CompletionResponse{
		Text:         textBuf.String(),
		Reasoning:    reasoningBuf.String(),
		ToolCalls:    toolCalls,
		FinishReason: finishReason,
		Usage:        usage,
	}, nil
}

// OfflineProvider is a deterministic Chinese car-intent fallback used when no API key is configured.
type OfflineProvider struct {
	model string
}

func (p *OfflineProvider) Name() string  { return "offline" }
func (p *OfflineProvider) Model() string { return p.model }

var (
	reTempC   = regexp.MustCompile(`(\d{2})(?:\.\d+)?\s*(?:度|℃|°c|°C)`)
	rePercent = regexp.MustCompile(`(\d{1,3})\s*%`)
	reWindLv  = regexp.MustCompile(`风量?\s*(?:调到|设为|到)?\s*([1-7])\s*(?:档|级)?`)
	reDest    = regexp.MustCompile(`(?:导航到|导航去|带我去|开车去|去)\s*([^，。！？,.!?]+)`)
	reMusic   = regexp.MustCompile(`(?:播放|放一首|想听|听一下|来一首)\s*([^，。！？,.!?]+)`)
)

func (p *OfflineProvider) StreamComplete(_ context.Context, req CompletionRequest, cb StreamCallbacks) (CompletionResponse, error) {
	if len(req.Messages) == 0 {
		return p.emitText("离线车载助手已就绪，请说出您的指令（例如：空调调到22度、查一下电量胎压、导航去首都机场）。", "", cb), nil
	}

	last := req.Messages[len(req.Messages)-1]
	if last.Role == "tool" {
		return p.summarizeToolResults(req.Messages, cb), nil
	}

	userText := latestUserText(req.Messages)
	lower := strings.ToLower(userText)

	if tc, reason, ok := matchChineseIntent(userText, lower); ok {
		if cb.OnReasoning != nil && reason != "" {
			cb.OnReasoning(reason)
		}
		return CompletionResponse{
			Reasoning:    reason,
			ToolCalls:    []ToolCall{tc},
			FinishReason: "tool_calls",
			Usage: Usage{
				PromptTokens:     len([]rune(userText)),
				CompletionTokens: len([]rune(tc.Arguments)),
				TotalTokens:      len([]rune(userText)) + len([]rune(tc.Arguments)),
			},
		}, nil
	}

	reply := "当前为离线确定性模式，暂未识别具体车控指令。支持：座舱布局编排（驻车休憩/导航优先/默认三栏/极客三电/伴驾/音乐剧场/驾驶态自适应/撤销）、动态壁纸（深海/星海/雨夜/晨曦/视频）、唤醒词定制与鲸鱼娘人设/语音控制、小迪全车控（氛围灯/阅读灯/后备箱/后视镜折叠/屏幕亮度旋转息屏亮屏/行车记录仪/收音机/拨号/精确音量/转交小迪）、查电量/胎压/续航、行程能耗账本、哨兵守卫、车况遥测、分屏互联、空调、座椅、车窗/天窗、净化、门锁、驾驶模式、导航、音乐、媒体、应用、OBD诊断、能耗建议、保养、天气、场景宏。"
	return p.emitText(reply, "未命中离线车控规则，返回支持清单", cb), nil
}

func (p *OfflineProvider) emitText(text, reason string, cb StreamCallbacks) CompletionResponse {
	if cb.OnReasoning != nil && reason != "" {
		cb.OnReasoning(reason)
	}
	if cb.OnText != nil && text != "" {
		cb.OnText(text)
	}
	return CompletionResponse{
		Text:         text,
		Reasoning:    reason,
		FinishReason: "stop",
		Usage: Usage{
			CompletionTokens: len([]rune(text)),
			TotalTokens:      len([]rune(text)),
		},
	}
}

func (p *OfflineProvider) summarizeToolResults(msgs []Message, cb StreamCallbacks) CompletionResponse {
	// Gather trailing tool messages from the latest tool execution batch.
	var results []Message
	for i := len(msgs) - 1; i >= 0; i-- {
		if msgs[i].Role != "tool" {
			break
		}
		results = append(results, msgs[i])
	}
	var sb strings.Builder
	for i := len(results) - 1; i >= 0; i-- {
		m := results[i]
		var data map[string]any
		if err := json.Unmarshal([]byte(m.Content), &data); err != nil {
			sb.WriteString(fmt.Sprintf("%s: %s", m.Name, m.Content))
		} else {
			if errMsg, ok := data["error"].(string); ok && errMsg != "" {
				sb.WriteString(fmt.Sprintf("未能执行 %s：%s", m.Name, errMsg))
			} else if summary, ok := data["summary"].(string); ok && summary != "" {
				sb.WriteString(summary)
			} else if msg, ok := data["message"].(string); ok && msg != "" {
				sb.WriteString(msg)
			} else {
				sb.WriteString(fmt.Sprintf("已完成 %s。", m.Name))
			}
			if warn, ok := data["safety_warning"].(string); ok && warn != "" {
				sb.WriteString("\n安全提示：")
				sb.WriteString(warn)
			}
		}
		if i > 0 {
			sb.WriteString("\n")
		}
	}
	return p.emitText(sb.String(), "离线模式汇总工具执行结果", cb)
}

func latestUserText(msgs []Message) string {
	for i := len(msgs) - 1; i >= 0; i-- {
		if msgs[i].Role == "user" {
			return strings.TrimSpace(msgs[i].Content)
		}
	}
	return ""
}

func stripWakePrefix(s string) string {
	t := strings.TrimSpace(s)
	if strings.HasPrefix(t, "大肥鱼伴驾") || strings.HasPrefix(t, "大肥鱼人设") {
		return t
	}
	prefixes := []string{"你好大肥鱼", "你好小鲸鱼", "你好小迪", "大肥鱼", "小鲸鱼"}
	for _, p := range prefixes {
		if strings.HasPrefix(t, p) {
			rest := strings.TrimLeft(strings.TrimPrefix(t, p), "，,、。！!？? ")
			if rest != "" {
				return rest
			}
		}
	}
	return t
}

func extractAfterAny(raw string, prefixes ...string) string {
	for _, p := range prefixes {
		if idx := strings.Index(raw, p); idx >= 0 {
			val := strings.Trim(strings.TrimSpace(raw[idx+len(p):]), "“”\"'。！？,.!? ")
			if val != "" {
				return val
			}
		}
	}
	return ""
}

func matchChineseIntent(raw, lower string) (ToolCall, string, bool) {
	raw = stripWakePrefix(raw)
	lower = strings.ToLower(raw)

	makeTC := func(name string, args map[string]any, reason string) (ToolCall, string, bool) {
		b, _ := json.Marshal(args)
		return ToolCall{
			ID:        "offline_call_1",
			Name:      name,
			Arguments: string(b),
		}, reason, true
	}

	// HanSpace 2.1 wake word customization
	if containsAny(raw, "把唤醒词改成", "修改唤醒词为", "唤醒词改为", "恢复默认唤醒词", "关闭语音唤醒", "开启语音唤醒", "唤醒词设置") ||
		containsAny(lower, "set wake word", "reset wake word", "disable wake", "enable wake", "wake config") {
		switch {
		case containsAny(raw, "恢复默认唤醒词") || strings.Contains(lower, "reset wake word"):
			return makeTC("whale_persona_voice", map[string]any{"action": "set_wake_word", "wake_word": "你好大肥鱼"}, "命中恢复默认唤醒词指令")
		case containsAny(raw, "关闭语音唤醒") || strings.Contains(lower, "disable wake"):
			return makeTC("whale_persona_voice", map[string]any{"action": "set_wake_word", "wake_enabled": false}, "命中关闭语音唤醒指令")
		case containsAny(raw, "开启语音唤醒") || strings.Contains(lower, "enable wake"):
			return makeTC("whale_persona_voice", map[string]any{"action": "set_wake_word", "wake_enabled": true}, "命中开启语音唤醒指令")
		case containsAny(raw, "唤醒词设置") || strings.Contains(lower, "wake config"):
			return makeTC("whale_persona_voice", map[string]any{"action": "get_wake_config"}, "命中查询唤醒词配置指令")
		default:
			kw := extractAfterAny(raw, "把唤醒词改成", "修改唤醒词为", "唤醒词改为", "set wake word to", "set wake word")
			if kw == "" {
				kw = "你好大肥鱼"
			}
			return makeTC("whale_persona_voice", map[string]any{"action": "set_wake_word", "wake_word": kw}, "命中自定义唤醒词指令")
		}
	}

	// HanSpace 2.1 wallpapers & adaptive layout
	if containsAny(raw, "驾驶态自适应", "自动切换布局", "智能适应布局") || containsAny(lower, "auto adapt layout", "auto_adapt") {
		enabled := !containsAny(raw, "关", "停", "禁") && !strings.Contains(lower, "off")
		return makeTC("cockpit_layout_compose", map[string]any{"action": "auto_adapt", "enabled": enabled}, "命中驾驶态自适应布局开关")
	}
	if containsAny(raw, "深海壁纸", "鲸光壁纸", "动态壁纸", "星海壁纸", "星空壁纸", "雨夜壁纸", "霓虹壁纸", "晨曦壁纸", "流云壁纸", "视频壁纸", "极光壁纸") ||
		containsAny(lower, "live_ocean", "live_starlight", "live_rain_neon", "live_dawn", "video wallpaper") {
		mode := "live_ocean"
		switch {
		case containsAny(raw, "星海", "星空") || strings.Contains(lower, "starlight"):
			mode = "live_starlight"
		case containsAny(raw, "雨夜", "霓虹") || strings.Contains(lower, "rain_neon"):
			mode = "live_rain_neon"
		case containsAny(raw, "晨曦", "流云", "极光") || strings.Contains(lower, "dawn"):
			mode = "live_dawn"
		case containsAny(raw, "视频") || strings.Contains(lower, "video"):
			mode = "video"
		}
		return makeTC("cockpit_layout_compose", map[string]any{"action": "set_wallpaper", "wallpaper_mode": mode}, "命中座舱动态壁纸切换指令")
	}

	// HanSpace 2.0/2.1 cockpit layout compose / presets / undo / reset
	if containsAny(raw, "驻车模式", "休憩模式", "驻车休憩", "看壁纸", "壁纸模式", "放大地图", "导航优先", "恢复默认三栏", "恢复三栏", "默认三栏", "极客三电", "三电布局", "伴驾布局", "大肥鱼伴驾", "音乐剧场", "歌词布局", "撤销布局", "当前布局", "布局预设", "有哪些布局") ||
		containsAny(lower, "parked lounge", "parked_lounge", "nav focus", "nav_focus", "reset layout", "three column", "default_three_col", "ev geek", "ev_geek", "pilot companion", "pilot_companion", "music theater", "music_theater", "undo layout", "list presets", "layout status") {
		switch {
		case containsAny(raw, "撤销布局") || strings.Contains(lower, "undo layout"):
			return makeTC("cockpit_layout_compose", map[string]any{"action": "undo"}, "命中座舱布局撤销指令")
		case containsAny(raw, "恢复默认三栏", "恢复三栏", "默认三栏") || containsAny(lower, "reset layout", "three column", "default_three_col"):
			return makeTC("cockpit_layout_compose", map[string]any{"action": "reset"}, "命中恢复默认三栏布局指令")
		case containsAny(raw, "布局预设", "有哪些布局") || strings.Contains(lower, "list presets"):
			return makeTC("cockpit_layout_compose", map[string]any{"action": "list_presets"}, "命中布局预设列表查询")
		case containsAny(raw, "当前布局") || strings.Contains(lower, "layout status"):
			return makeTC("cockpit_layout_compose", map[string]any{"action": "get"}, "命中当前座舱布局查询")
		case containsAny(raw, "驻车模式", "休憩模式", "驻车休憩", "看壁纸", "壁纸模式") || containsAny(lower, "parked lounge", "parked_lounge"):
			return makeTC("cockpit_layout_compose", map[string]any{"action": "preset", "preset_id": "parked_lounge"}, "命中驻车休憩壁纸布局预设")
		case containsAny(raw, "放大地图", "导航优先") || containsAny(lower, "nav focus", "nav_focus"):
			return makeTC("cockpit_layout_compose", map[string]any{"action": "preset", "preset_id": "nav_focus"}, "命中导航优先布局预设")
		case containsAny(raw, "极客三电", "三电布局") || containsAny(lower, "ev geek", "ev_geek"):
			return makeTC("cockpit_layout_compose", map[string]any{"action": "preset", "preset_id": "ev_geek"}, "命中极客三电布局预设")
		case containsAny(raw, "伴驾布局", "大肥鱼伴驾") || containsAny(lower, "pilot companion", "pilot_companion"):
			return makeTC("cockpit_layout_compose", map[string]any{"action": "preset", "preset_id": "pilot_companion"}, "命中鲸鱼娘伴驾布局预设")
		case containsAny(raw, "音乐剧场", "歌词布局") || containsAny(lower, "music theater", "music_theater"):
			return makeTC("cockpit_layout_compose", map[string]any{"action": "preset", "preset_id": "music_theater"}, "命中音乐剧场布局预设")
		}
	}

	// HanSpace 2.1 XiaoDi cabin & system parity
	if containsAny(raw, "氛围灯", "阅读灯", "车内灯", "后备箱", "尾门", "后视镜", "屏幕亮度", "亮度调", "旋转屏幕", "竖屏", "横屏", "息屏", "亮屏", "回到桌面", "行车记录仪", "紧急录影", "收音机", "广播", "打电话", "拨打", "呼叫小迪", "转交小迪", "打开小迪") ||
		containsAny(lower, "ambient light", "cabin light", "open trunk", "close trunk", "fold mirror", "unfold mirror", "dashcam", "open radio", "handoff xiaodi") {
		switch {
		case containsAny(raw, "氛围灯") || strings.Contains(lower, "ambient light"):
			args := map[string]any{"action": "ambient_light", "on": !containsAny(raw, "关", "停")}
			for _, c := range []string{"蓝", "青", "紫", "红", "橙", "绿", "白", "粉", "金"} {
				if strings.Contains(raw, c) {
					args["color"] = c
					break
				}
			}
			if m := rePercent.FindStringSubmatch(raw); len(m) == 2 {
				if v, err := strconv.Atoi(m[1]); err == nil {
					args["brightness"] = v
				}
			}
			return makeTC("byd_xiaodi_cabin_system", args, "命中小迪氛围灯控制指令")
		case containsAny(raw, "阅读灯", "车内灯") || strings.Contains(lower, "cabin light"):
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": "cabin_light", "on": !containsAny(raw, "关", "停")}, "命中小迪车内阅读灯控制指令")
		case containsAny(raw, "后备箱", "尾门") || containsAny(lower, "open trunk", "close trunk"):
			act := "trunk_open"
			if containsAny(raw, "关", "合上") || strings.Contains(lower, "close trunk") {
				act = "trunk_close"
			}
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": act}, "命中小迪后备箱控制指令（高风险）")
		case containsAny(raw, "后视镜") || containsAny(lower, "fold mirror", "unfold mirror"):
			act := "mirror_fold"
			if containsAny(raw, "展开", "打开") || strings.Contains(lower, "unfold mirror") {
				act = "mirror_unfold"
			}
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": act}, "命中小迪外后视镜折叠/展开指令（≤10km/h）")
		case containsAny(raw, "屏幕亮度", "亮度调"):
			bVal := 70
			if m := rePercent.FindStringSubmatch(raw); len(m) == 2 {
				if v, err := strconv.Atoi(m[1]); err == nil {
					bVal = v
				}
			} else if containsAny(raw, "暗", "低") {
				bVal = 30
			} else if containsAny(raw, "亮", "高", "最亮") {
				bVal = 95
			}
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": "screen_brightness", "brightness": bVal}, "命中小迪屏幕亮度调节指令")
		case containsAny(raw, "旋转屏幕", "竖屏", "横屏"):
			orient := "toggle"
			if strings.Contains(raw, "竖屏") {
				orient = "portrait"
			} else if strings.Contains(raw, "横屏") {
				orient = "landscape"
			}
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": "screen_rotate", "orientation": orient}, "命中小迪旋转屏指令")
		case strings.Contains(raw, "息屏"):
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": "screen_off"}, "命中小迪息屏指令")
		case strings.Contains(raw, "亮屏"):
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": "screen_on"}, "命中小迪亮屏指令")
		case strings.Contains(raw, "回到桌面"):
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": "go_home"}, "命中小迪回到桌面指令")
		case containsAny(raw, "紧急录影") || (strings.Contains(lower, "dashcam") && strings.Contains(lower, "lock")):
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": "dashcam_lock"}, "命中小迪行车记录仪紧急锁存")
		case containsAny(raw, "行车记录仪") || strings.Contains(lower, "dashcam"):
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": "dashcam_photo"}, "命中小迪行车记录仪抓拍")
		case containsAny(raw, "收音机", "广播") || strings.Contains(lower, "open radio"):
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": "open_radio"}, "命中小迪收音机指令")
		case containsAny(raw, "打电话", "拨打"):
			target := extractAfterAny(raw, "打电话给", "拨打", "打电话")
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": "dial_phone", "contact_name": target}, "命中小迪拨号指令（仅 ACTION_DIAL）")
		case containsAny(raw, "呼叫小迪", "转交小迪", "打开小迪") || strings.Contains(lower, "handoff xiaodi"):
			return makeTC("byd_xiaodi_cabin_system", map[string]any{"action": "handoff_xiaodi"}, "命中转交原厂小迪助手指令")
		}
	}

	// HanSpace 2.0 DeepSeek whale persona & voice mode
	if containsAny(raw, "开启鲸鱼娘", "大肥鱼人设", "切换大肥鱼", "开启人设", "专业模式", "关闭人设", "关闭鲸鱼娘", "闭嘴", "别说了", "停止播报", "你胖了", "大肥鱼", "人设状态", "语音状态", "实时语音", "混合语音") ||
		containsAny(lower, "whale persona", "enable whale", "disable whale", "professional mode", "stop talking", "stop speaking", "stop speech", "whale status", "realtime_ws") {
		switch {
		case containsAny(raw, "闭嘴", "别说了", "停止播报") || containsAny(lower, "stop talking", "stop speaking", "stop speech"):
			return makeTC("whale_persona_voice", map[string]any{"action": "stop_speech"}, "命中停止播报指令")
		case containsAny(raw, "专业模式", "关闭人设", "关闭鲸鱼娘") || containsAny(lower, "professional mode", "disable whale"):
			return makeTC("whale_persona_voice", map[string]any{"action": "set_persona", "enabled": false}, "命中切换专业模式指令")
		case containsAny(raw, "开启鲸鱼娘", "大肥鱼人设", "切换大肥鱼", "开启人设") || containsAny(lower, "whale persona", "enable whale"):
			return makeTC("whale_persona_voice", map[string]any{"action": "set_persona", "enabled": true}, "命中开启鲸鱼娘人设指令")
		case containsAny(raw, "实时语音") || strings.Contains(lower, "realtime_ws"):
			return makeTC("whale_persona_voice", map[string]any{"action": "voice_mode", "mode": "realtime_ws"}, "命中切换实时语音模式")
		case containsAny(raw, "混合语音"):
			return makeTC("whale_persona_voice", map[string]any{"action": "voice_mode", "mode": "hybrid"}, "命中切换混合语音模式")
		case containsAny(raw, "人设状态", "语音状态") || strings.Contains(lower, "whale status"):
			return makeTC("whale_persona_voice", map[string]any{"action": "status"}, "命中鲸鱼娘人设与语音状态查询")
		default: // 你胖了 / 大肥鱼
			return makeTC("whale_persona_voice", map[string]any{"action": "set_emotion", "emotion": "shy_tsundere"}, "命中大肥鱼害羞傲娇互动")
		}
	}

	// Telemetry push / preview (WeCom / DingTalk / Feishu / Home Assistant / ABRP)
	if containsAny(raw, "推送车况", "发送车况", "企业微信", "钉钉", "飞书", "预览遥测", "遥测推送") ||
		containsAny(lower, "home assistant", "home_assistant", "wecom", "dingtalk", "feishu", "abrp", "push telemetry", "preview telemetry") {
		target := "configured"
		switch {
		case containsAny(raw, "企业微信") || strings.Contains(lower, "wecom"):
			target = "wecom"
		case containsAny(raw, "钉钉") || strings.Contains(lower, "dingtalk"):
			target = "dingtalk"
		case containsAny(raw, "飞书") || strings.Contains(lower, "feishu"):
			target = "feishu"
		case containsAny(lower, "home assistant", "home_assistant"):
			target = "home_assistant"
		case strings.Contains(lower, "abrp"):
			target = "abrp"
		}
		action := "push"
		if containsAny(raw, "预览") || strings.Contains(lower, "preview") {
			action = "preview"
		}
		return makeTC("byd_telemetry_push", map[string]any{"action": action, "target": target}, "命中车况遥测预览/推送指令")
	}

	// Sentry / parking guard / 12V guardian
	if containsAny(raw, "开启哨兵", "打开哨兵", "关闭哨兵", "停用哨兵", "哨兵模式", "哨兵状态", "哨兵事件", "驻车守卫", "电瓶保护", "12V状态") ||
		containsAny(lower, "12v状态", "sentry mode", "sentry status", "sentry events", "arm sentry", "disarm sentry", "parking guard", "12v status") {
		action := "status"
		switch {
		case containsAny(raw, "关闭", "停用", "撤防") || containsAny(lower, "disarm", "turn off"):
			action = "disarm"
		case containsAny(raw, "开启", "打开", "布防") || containsAny(lower, "arm sentry", "turn on"):
			action = "arm"
		case containsAny(raw, "事件", "记录", "报警") || strings.Contains(lower, "event"):
			action = "events"
		}
		return makeTC("byd_sentry_guardian", map[string]any{"action": action}, "命中哨兵守卫/12V电瓶保护指令")
	}

	// Trip / charge / vampire-drain ledger
	if containsAny(raw, "最近行程", "行程统计", "行程账本", "能耗趋势", "充电记录", "实际续航", "真实续航", "驻车掉电", "7天能耗") ||
		containsAny(lower, "trip stats", "trip ledger", "projected range", "vampire drain", "charge history") {
		return makeTC("byd_trip_energy_ledger", map[string]any{"scope": "summary"}, "命中DM-i行程与能耗账本查询")
	}

	// Split screen & phone interconnect (before navigation/app launch)
	if containsAny(raw, "开启分屏", "导航音乐分屏", "分屏", "投屏互联", "手机互联", "检测互联") ||
		containsAny(lower, "split screen", "split_screen", "carplay", "android auto", "androidauto", "hicar", "carlife", "carlink", "diplay", "diauto") {
		args := map[string]any{}
		switch {
		case containsAny(raw, "分屏") || containsAny(lower, "split screen", "split_screen"):
			args["action"] = "split_screen"
		case containsAny(raw, "检测", "有哪些", "已安装") || strings.Contains(lower, "detect"):
			args["action"] = "detect"
		default:
			args["action"] = "interconnect"
			switch {
			case strings.Contains(lower, "diplay"):
				args["protocol"] = "diplay"
			case strings.Contains(lower, "diauto"):
				args["protocol"] = "diauto"
			case strings.Contains(lower, "carplay"):
				args["protocol"] = "carplay"
			case containsAny(lower, "android auto", "androidauto"):
				args["protocol"] = "androidauto"
			case strings.Contains(lower, "hicar"):
				args["protocol"] = "hicar"
			case strings.Contains(lower, "carlife"):
				args["protocol"] = "carlife"
			case strings.Contains(lower, "carlink"):
				args["protocol"] = "carlink"
			}
		}
		return makeTC("byd_split_interconnect", args, "命中分屏编排/手机互联指令")
	}

	// Scene macros
	if containsAny(raw, "午休", "休息模式", "小憩", "通勤模式", "回家模式", "离车模式", "速冷", "速暖", "一键换气", "场景") {
		scene := "rest"
		switch {
		case containsAny(raw, "通勤"):
			scene = "commute"
		case containsAny(raw, "回家"):
			scene = "home"
		case containsAny(raw, "离车"):
			scene = "away"
		case containsAny(raw, "速冷"):
			scene = "cool"
		case containsAny(raw, "速暖"):
			scene = "warm"
		case containsAny(raw, "换气"):
			scene = "ventilate"
		}
		return makeTC("dshgo_scene_macro", map[string]any{"scene": scene}, "命中场景宏指令")
	}

	// Door lock (HighRisk)
	if containsAny(raw, "锁车", "解锁", "门锁", "车门锁") {
		action := "lock"
		if containsAny(raw, "解锁", "打开门锁", "开锁") {
			action = "unlock"
		}
		return makeTC("byd_control_door_lock", map[string]any{"action": action}, "命中门锁控制指令（高风险操作）")
	}

	// OBD diagnose / clear DTC
	if containsAny(raw, "清除故障", "清码", "删除故障码") || (strings.Contains(lower, "clear") && strings.Contains(lower, "dtc")) {
		return makeTC("obd_diagnose_health", map[string]any{"action": "clear_dtc"}, "命中清除故障码指令（高风险操作）")
	}
	if containsAny(raw, "故障码", "体检", "诊断", "健康检查") || strings.Contains(lower, "obd") || strings.Contains(lower, "dtc") {
		return makeTC("obd_diagnose_health", map[string]any{"action": "scan"}, "命中车辆OBD健康诊断指令")
	}

	// Air purifier
	if containsAny(raw, "净化", "负离子", "绿净") || strings.Contains(lower, "pm2.5") || strings.Contains(lower, "pm25") {
		power := !containsAny(raw, "关", "停")
		return makeTC("byd_control_air_purifier", map[string]any{"purifier": power, "anion": power}, "命中绿净PM2.5/负离子净化指令")
	}

	// Seat comfort
	if containsAny(raw, "座椅通风", "座椅加热", "方向盘加热") {
		args := map[string]any{"seat": "driver"}
		if containsAny(raw, "副驾") {
			args["seat"] = "passenger"
		} else if containsAny(raw, "双座", "两个座椅", "主副驾") {
			args["seat"] = "both"
		}
		if containsAny(raw, "方向盘") {
			args["steering_heat"] = !containsAny(raw, "关", "停")
		}
		level := 2
		if containsAny(raw, "关", "停", "0档") {
			level = 0
		} else if containsAny(raw, "低", "1档", "一档", "小") {
			level = 1
		} else if containsAny(raw, "高", "2档", "二档", "最大", "强") {
			level = 2
		}
		if containsAny(raw, "通风") {
			args["vent_level"] = level
		}
		if containsAny(raw, "座椅加热") || (containsAny(raw, "加热") && !containsAny(raw, "方向盘")) {
			args["heat_level"] = level
		}
		return makeTC("byd_control_seat_comfort", args, "命中座椅/方向盘舒适控制指令")
	}

	// Windows / sunroof / sunshade
	if containsAny(raw, "车窗", "天窗", "遮阳帘", "透气", "开窗", "关窗") {
		args := map[string]any{"target": "windows"}
		if containsAny(raw, "天窗") && !containsAny(raw, "车窗") {
			args["target"] = "sunroof"
		} else if containsAny(raw, "遮阳帘") {
			args["target"] = "sunshade"
		} else if containsAny(raw, "所有", "全部", "全部窗") {
			args["target"] = "all"
		}
		switch {
		case containsAny(raw, "透气", "微开", "缝"):
			args["action"] = "ventilate"
			args["window_pct"] = 15
		case containsAny(raw, "关", "合上", "闭"):
			args["action"] = "close"
			args["window_pct"] = 0
			args["sunroof_pct"] = 0
			args["sunshade_pct"] = 0
		default:
			args["action"] = "open"
			pct := 100
			if m := rePercent.FindStringSubmatch(raw); len(m) == 2 {
				if v, err := strconv.Atoi(m[1]); err == nil && v >= 0 && v <= 100 {
					pct = v
				}
			}
			if args["target"] == "sunroof" {
				args["sunroof_pct"] = pct
			} else if args["target"] == "sunshade" {
				args["sunshade_pct"] = pct
			} else {
				args["window_pct"] = pct
			}
		}
		return makeTC("byd_control_windows_sunroof", args, "命中车窗/天窗/遮阳帘控制指令")
	}

	// AC control
	if containsAny(raw, "空调", "温度", "除霜", "内循环", "外循环", "太热", "太冷", "风量") {
		args := map[string]any{}
		if containsAny(raw, "关闭空调", "关空调", "关掉空调") {
			args["power"] = false
		} else if containsAny(raw, "开空调", "打开空调", "空调") {
			args["power"] = true
		}
		if m := reTempC.FindStringSubmatch(raw); len(m) == 2 {
			if temp, err := strconv.Atoi(m[1]); err == nil && temp >= 17 && temp <= 32 {
				args["temp_c"] = temp
				args["power"] = true
			}
		}
		if containsAny(raw, "副驾") {
			args["zone"] = "passenger"
		} else if containsAny(raw, "主驾") {
			args["zone"] = "driver"
		} else {
			args["zone"] = "both"
		}
		if m := reWindLv.FindStringSubmatch(raw); len(m) == 2 {
			if lv, err := strconv.Atoi(m[1]); err == nil {
				args["wind_level"] = lv
			}
		}
		if containsAny(raw, "内循环") {
			args["cycle"] = "internal"
		} else if containsAny(raw, "外循环") {
			args["cycle"] = "external"
		}
		if containsAny(raw, "前除霜", "除雾", "除霜") {
			args["front_defrost"] = !containsAny(raw, "关")
		}
		if containsAny(raw, "后除霜") {
			args["rear_defrost"] = !containsAny(raw, "关")
		}
		return makeTC("byd_control_ac", args, "命中空调控制指令")
	}

	// Energy advisor (before driving features so queries route to advisor)
	if containsAny(raw, "建议", "够不够", "能跑", "能耗", "冬天", "高速", "规划", "怎么开省电") && containsAny(raw, "电", "续航", "模式", "保电", "soc", "能耗", "高速", "冬天") {
		args := map[string]any{}
		if containsAny(raw, "高速") {
			args["highway"] = true
		}
		if containsAny(raw, "冬", "冷", "零下") {
			args["outdoor_temp_c"] = -5
		}
		return makeTC("dmi_energy_advisor", args, "命中DM-i能耗建议查询")
	}

	// Driving features
	if containsAny(raw, "动能回收", "保电", "纯电模式", "混动模式", "强制保电", "切换ev", "切换hev") ||
		(strings.Contains(lower, "soc") && containsAny(raw, "设", "调", "目标", "改")) ||
		(containsAny(raw, "模式") && (strings.Contains(lower, "ev") || strings.Contains(lower, "hev"))) {
		args := map[string]any{}
		if containsAny(raw, "较大", "强回收") {
			args["energy_feedback"] = 2
		} else if containsAny(raw, "标准", "弱回收") {
			args["energy_feedback"] = 1
		}
		if m := rePercent.FindStringSubmatch(raw); len(m) == 2 {
			if v, err := strconv.Atoi(m[1]); err == nil && v >= 25 && v <= 70 {
				args["soc_target"] = v
			}
		}
		if strings.Contains(lower, "hev") || containsAny(raw, "混动") {
			args["drive_mode"] = "HEV"
		} else if strings.Contains(lower, "ev") || containsAny(raw, "纯电") {
			args["drive_mode"] = "EV"
		}
		return makeTC("byd_control_driving_features", args, "命中DM-i驾驶与保电参数设置")
	}

	// Maintenance manager
	if containsAny(raw, "保养", "首保", "机油", "滤芯", "校准", "变速箱油") {
		return makeTC("dmi_maintenance_manager", map[string]any{"action": "status"}, "命中DM-i双里程保养管理")
	}

	// Weather & air quality
	if containsAny(raw, "天气", "空气质量", "雾霾", "气温") {
		city := "北京"
		for _, c := range []string{"上海", "广州", "深圳", "杭州", "成都", "武汉", "西安", "南京", "重庆", "苏州", "天津", "北京"} {
			if strings.Contains(raw, c) {
				city = c
				break
			}
		}
		return makeTC("china_weather_air", map[string]any{"city": city}, "命中天气与空气质量查询")
	}

	// Navigation
	if containsAny(raw, "导航", "去", "路线") {
		dest := "最近的充电站"
		if m := reDest.FindStringSubmatch(raw); len(m) == 2 {
			d := strings.TrimSpace(m[1])
			if d != "" {
				dest = d
			}
		}
		return makeTC("china_navigate", map[string]any{"destination": dest}, "命中高德/百度车机导航指令")
	}

	// Music playback
	if containsAny(raw, "播放", "放一首", "听歌", "音乐", "想听", "来一首") {
		query := "轻音乐"
		if m := reMusic.FindStringSubmatch(raw); len(m) == 2 {
			q := strings.TrimSpace(m[1])
			if q != "" {
				query = q
			}
		}
		return makeTC("china_play_music", map[string]any{"query": query}, "命中车载音乐播放指令")
	}

	// Media control
	if containsAny(raw, "暂停", "继续播放", "下一首", "上一首", "音量", "静音") {
		action := "toggle"
		switch {
		case containsAny(raw, "暂停"):
			action = "pause"
		case containsAny(raw, "继续"):
			action = "play"
		case containsAny(raw, "下一首"):
			action = "next"
		case containsAny(raw, "上一首"):
			action = "prev"
		case containsAny(raw, "静音"):
			action = "mute"
		case containsAny(raw, "大声", "音量+", "调高音量"):
			action = "volume_up"
		case containsAny(raw, "小声", "音量-", "调低音量"):
			action = "volume_down"
		}
		return makeTC("car_media_control", map[string]any{"action": action}, "命中媒体播放控制指令")
	}

	// App launch
	if containsAny(raw, "打开") && containsAny(raw, "高德", "百度", "网易云", "qq音乐", "b站", "哔哩", "全景", "360", "酷狗", "喜马拉雅", "应用") {
		app := "com.autonavi.amapauto"
		switch {
		case containsAny(raw, "全景", "360"):
			app = "com.byd.avc"
		case containsAny(raw, "网易云"):
			app = "com.netease.cloudmusic.iot"
		case containsAny(lower, "qq音乐"):
			app = "com.tencent.qqmusiccar"
		case containsAny(raw, "百度"):
			app = "com.baidu.naviauto"
		case containsAny(raw, "喜马拉雅"):
			app = "com.ximalaya.ting.android.car"
		case containsAny(lower, "b站") || containsAny(raw, "哔哩"):
			app = "tv.danmaku.bili"
		}
		return makeTC("car_launch_app", map[string]any{"app": app}, "命中车机应用启动指令")
	}

	// Vehicle status query
	if containsAny(raw, "电量", "胎压", "续航", "状态", "车速", "挡位", "温度", "里程", "车辆", "查询", "多少") {
		return makeTC("byd_query_vehicle_status", map[string]any{"scope": "all"}, "命中车辆状态查询指令")
	}

	return ToolCall{}, "", false
}

func containsAny(s string, keywords ...string) bool {
	for _, kw := range keywords {
		if strings.Contains(s, kw) {
			return true
		}
	}
	return false
}
