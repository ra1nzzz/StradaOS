package harness

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"sync"
	"time"
)

const (
	DefaultMaxSteps           = 8
	DefaultMaxToolCalls       = 16
	DefaultMaxOutputTokens    = 2048
	DefaultTurnBudgetBytes    = 262144
	DefaultHistoryBudgetBytes = 4194304
	DefaultDeadline           = 2 * time.Minute
)

var (
	ErrBusy           = errors.New("agent is busy with an active turn")
	ErrClosed         = errors.New("agent is closed")
	ErrBudgetExceeded = errors.New("token/byte budget exceeded")
	ErrMaxSteps       = errors.New("max steps exceeded")
	ErrMaxToolCalls   = errors.New("max tool calls exceeded")
)

// ToolExecutor invokes a named tool and returns a structured result map.
type ToolExecutor func(ctx context.Context, name string, args map[string]any) (map[string]any, error)

// Options configures the runtime bounds and integrations for an Agent.
type Options struct {
	MaxSteps           int
	MaxToolCalls       int
	MaxOutputTokens    int
	TurnBudgetBytes    int
	HistoryBudgetBytes int
	Deadline           time.Duration
	SystemPrompt       string
	SafetyGate         *SafetyGate
	VehicleStateFn     func() VehicleContext
	EventCallback      func(Event)
	Session            *SessionLog
	Tools              []ToolSpec
	ExecuteTool        ToolExecutor
}

func (o Options) withDefaults() Options {
	if o.MaxSteps <= 0 {
		o.MaxSteps = DefaultMaxSteps
	}
	if o.MaxToolCalls <= 0 {
		o.MaxToolCalls = DefaultMaxToolCalls
	}
	if o.MaxOutputTokens <= 0 {
		o.MaxOutputTokens = DefaultMaxOutputTokens
	}
	if o.TurnBudgetBytes <= 0 {
		o.TurnBudgetBytes = DefaultTurnBudgetBytes
	}
	if o.HistoryBudgetBytes <= 0 {
		o.HistoryBudgetBytes = DefaultHistoryBudgetBytes
	}
	if o.Deadline <= 0 {
		o.Deadline = DefaultDeadline
	}
	if o.SafetyGate == nil {
		o.SafetyGate = NewSafetyGate(nil)
	}
	if o.VehicleStateFn == nil {
		o.VehicleStateFn = func() VehicleContext { return VehicleContext{Gear: "P", SpeedKmh: 0} }
	}
	return o
}

// ToolCallRecord summarizes one tool execution inside Result.
type ToolCallRecord struct {
	ID         string         `json:"id"`
	Name       string         `json:"name"`
	Args       map[string]any `json:"args"`
	Result     map[string]any `json:"result,omitempty"`
	Tier       string         `json:"tier"`
	Downgraded bool           `json:"downgraded,omitempty"`
	Approved   bool           `json:"approved,omitempty"`
	Warning    string         `json:"warning,omitempty"`
	Error      string         `json:"error,omitempty"`
}

// Result is returned by Agent.Run when a turn finishes.
type Result struct {
	Text      string           `json:"text"`
	Reasoning string           `json:"reasoning,omitempty"`
	ToolCalls []ToolCallRecord `json:"tool_calls,omitempty"`
	Events    []Event          `json:"events,omitempty"`
	Usage     Usage            `json:"usage"`
	Steps     int              `json:"steps"`
	SessionID string           `json:"session_id"`
}

// Agent runs bounded, safety-gated multi-step LLM tool loops against a SessionLog.
type Agent struct {
	provider Provider
	opts     Options
	session  *SessionLog

	mu      sync.Mutex
	running bool
	closed  bool
	cancel  context.CancelFunc
}

// NewAgent builds an Agent around provider and opts.
func NewAgent(provider Provider, opts Options) (*Agent, error) {
	if provider == nil {
		return nil, errors.New("provider is required")
	}
	opts = opts.withDefaults()
	session := opts.Session
	if session == nil {
		var err error
		session, err = NewSessionLog("", "")
		if err != nil {
			return nil, err
		}
	}
	return &Agent{
		provider: provider,
		opts:     opts,
		session:  session,
	}, nil
}

// Session returns the underlying SessionLog.
func (a *Agent) Session() *SessionLog { return a.session }

// Provider returns the active LLM provider.
func (a *Agent) Provider() Provider { return a.provider }

// History returns committed session history.
func (a *Agent) History() []Message { return a.session.History() }

// Cancel aborts any active Run turn.
func (a *Agent) Cancel() {
	a.mu.Lock()
	cancel := a.cancel
	a.mu.Unlock()
	if cancel != nil {
		cancel()
	}
}

// Reset clears committed conversation history and events when idle.
func (a *Agent) Reset() error {
	a.mu.Lock()
	if a.running {
		a.mu.Unlock()
		return ErrBusy
	}
	a.mu.Unlock()
	return a.session.Reset()
}

// Close stops future turns and cancels any in-flight turn.
func (a *Agent) Close() error {
	a.mu.Lock()
	a.closed = true
	cancel := a.cancel
	a.mu.Unlock()
	if cancel != nil {
		cancel()
	}
	return nil
}

// Run executes a single bounded user turn synchronously and commits history only on success.
func (a *Agent) Run(ctx context.Context, prompt string) (Result, error) {
	prompt = strings.TrimSpace(prompt)
	if prompt == "" {
		return Result{}, errors.New("prompt must not be empty")
	}

	a.mu.Lock()
	if a.closed {
		a.mu.Unlock()
		return Result{}, ErrClosed
	}
	if a.running {
		a.mu.Unlock()
		return Result{}, ErrBusy
	}
	turnCtx, cancel := context.WithTimeout(ctx, a.opts.Deadline)
	a.running = true
	a.cancel = cancel
	a.mu.Unlock()

	defer func() {
		cancel()
		a.mu.Lock()
		a.running = false
		a.cancel = nil
		a.mu.Unlock()
	}()

	res := Result{SessionID: a.session.SessionID()}
	committed := false
	a.session.BeginTurn()
	defer func() {
		if !committed {
			// Failed, cancelled, or budget-exceeded turns must never pollute history.
			a.session.Rollback()
		}
	}()

	emit := func(ev Event) {
		clean := a.session.AppendEvent(ev)
		res.Events = append(res.Events, clean)
		if a.opts.EventCallback != nil {
			a.opts.EventCallback(clean)
		}
	}

	if a.opts.SystemPrompt != "" && len(a.session.History()) == 0 {
		a.session.Stage(Message{Role: "system", Content: a.opts.SystemPrompt})
	}
	a.session.Stage(Message{Role: "user", Content: prompt})

	turnBytes := len(prompt)
	if turnBytes > a.opts.TurnBudgetBytes {
		return res, fmt.Errorf("%w: prompt exceeds turn budget (%d > %d)", ErrBudgetExceeded, turnBytes, a.opts.TurnBudgetBytes)
	}

	toolCallsExecuted := 0
	var reasoningAll strings.Builder

	for step := 1; step <= a.opts.MaxSteps; step++ {
		if err := turnCtx.Err(); err != nil {
			return res, err
		}
		res.Steps = step

		resp, err := a.provider.StreamComplete(turnCtx, CompletionRequest{
			Messages:  a.session.Conversation(),
			Tools:     a.opts.Tools,
			MaxTokens: a.opts.MaxOutputTokens,
		}, StreamCallbacks{
			OnText: func(delta string) {
				emit(Event{Type: "text", Content: delta})
			},
			OnReasoning: func(delta string) {
				emit(Event{Type: "reasoning", Content: delta})
			},
		})
		if err != nil {
			return res, err
		}

		res.Usage.PromptTokens += resp.Usage.PromptTokens
		res.Usage.CompletionTokens += resp.Usage.CompletionTokens
		res.Usage.TotalTokens += resp.Usage.TotalTokens
		if resp.Reasoning != "" {
			reasoningAll.WriteString(resp.Reasoning)
		}
		turnBytes += len(resp.Text) + len(resp.Reasoning)
		for _, tc := range resp.ToolCalls {
			turnBytes += len(tc.Name) + len(tc.Arguments)
		}
		if turnBytes > a.opts.TurnBudgetBytes {
			return res, fmt.Errorf("%w: turn bytes %d > %d", ErrBudgetExceeded, turnBytes, a.opts.TurnBudgetBytes)
		}

		a.session.Stage(Message{
			Role:             "assistant",
			Content:          resp.Text,
			ReasoningContent: resp.Reasoning,
			ToolCalls:        resp.ToolCalls,
		})

		if len(resp.ToolCalls) == 0 {
			res.Text = a.session.Scrubber().Scrub(resp.Text)
			res.Reasoning = a.session.Scrubber().Scrub(reasoningAll.String())

			if a.session.HistoryBytes()+a.session.StagedBytes() > a.opts.HistoryBudgetBytes {
				return res, fmt.Errorf("%w: history budget %d exceeded", ErrBudgetExceeded, a.opts.HistoryBudgetBytes)
			}
			if err := a.session.Commit(); err != nil {
				return res, err
			}
			committed = true
			return res, nil
		}

		for _, tc := range resp.ToolCalls {
			if err := turnCtx.Err(); err != nil {
				return res, err
			}
			toolCallsExecuted++
			if toolCallsExecuted > a.opts.MaxToolCalls {
				return res, fmt.Errorf("%w: %d > %d", ErrMaxToolCalls, toolCallsExecuted, a.opts.MaxToolCalls)
			}

			args, parseErr := parseArgsJSON(tc.Arguments)
			if parseErr != nil {
				errMsg := fmt.Sprintf("invalid JSON arguments for %s: %v", tc.Name, parseErr)
				resultMap := map[string]any{"ok": false, "error": errMsg}
				emit(Event{
					Type:     "tool_start",
					ToolName: tc.Name,
					CallID:   tc.ID,
				})
				emit(Event{
					Type:     "tool_end",
					ToolName: tc.Name,
					CallID:   tc.ID,
					Result:   resultMap,
					Err:      errMsg,
				})
				res.ToolCalls = append(res.ToolCalls, ToolCallRecord{
					ID:     tc.ID,
					Name:   tc.Name,
					Args:   map[string]any{},
					Result: resultMap,
					Tier:   a.opts.SafetyGate.TierOf(tc.Name).String(),
					Error:  errMsg,
				})
				rawResult, _ := json.Marshal(resultMap)
				turnBytes += len(rawResult)
				if turnBytes > a.opts.TurnBudgetBytes {
					return res, fmt.Errorf("%w: tool output pushed turn bytes to %d > %d", ErrBudgetExceeded, turnBytes, a.opts.TurnBudgetBytes)
				}
				a.session.Stage(Message{
					Role:       "tool",
					Name:       tc.Name,
					ToolCallID: tc.ID,
					Content:    string(rawResult),
				})
				continue
			}
			vctx := a.opts.VehicleStateFn()
			decision := a.opts.SafetyGate.Evaluate(turnCtx, tc.Name, args, vctx)

			if decision.RequiresApproval {
				approved := decision.Approved
				emit(Event{
					Type:     "approval",
					ToolName: tc.Name,
					CallID:   tc.ID,
					Args:     decision.EffectiveArgs,
					Approved: &approved,
					Content:  decision.Reason,
				})
			}

			rec := ToolCallRecord{
				ID:         tc.ID,
				Name:       tc.Name,
				Args:       a.session.Scrubber().ScrubMap(decision.EffectiveArgs),
				Tier:       decision.Tier.String(),
				Downgraded: decision.Downgraded,
				Approved:   decision.Approved,
				Warning:    decision.Warning,
			}

			emit(Event{
				Type:     "tool_start",
				ToolName: tc.Name,
				CallID:   tc.ID,
				Args:     decision.EffectiveArgs,
			})

			var resultMap map[string]any
			if !decision.Allowed {
				rec.Error = decision.Reason
				resultMap = map[string]any{
					"ok":    false,
					"error": decision.Reason,
					"tier":  decision.Tier.String(),
				}
				emit(Event{
					Type:     "tool_end",
					ToolName: tc.Name,
					CallID:   tc.ID,
					Result:   resultMap,
					Err:      decision.Reason,
				})
			} else if a.opts.ExecuteTool == nil {
				errMsg := fmt.Sprintf("tool executor not configured for %s", tc.Name)
				rec.Error = errMsg
				resultMap = map[string]any{"ok": false, "error": errMsg}
				emit(Event{
					Type:     "tool_end",
					ToolName: tc.Name,
					CallID:   tc.ID,
					Result:   resultMap,
					Err:      errMsg,
				})
			} else {
				execRes, execErr := a.opts.ExecuteTool(turnCtx, tc.Name, decision.EffectiveArgs)
				if execErr != nil {
					scrubbedErr := a.session.Scrubber().Scrub(execErr.Error())
					rec.Error = scrubbedErr
					resultMap = map[string]any{"ok": false, "error": scrubbedErr}
					emit(Event{
						Type:     "tool_end",
						ToolName: tc.Name,
						CallID:   tc.ID,
						Result:   resultMap,
						Err:      scrubbedErr,
					})
				} else {
					resultMap = a.session.Scrubber().ScrubMap(execRes)
					if resultMap == nil {
						resultMap = map[string]any{"ok": true}
					}
					if decision.Downgraded && decision.Warning != "" {
						resultMap["downgraded"] = true
						resultMap["safety_warning"] = decision.Warning
					}
					emit(Event{
						Type:     "tool_end",
						ToolName: tc.Name,
						CallID:   tc.ID,
						Result:   resultMap,
					})
				}
			}

			rec.Result = a.session.Scrubber().ScrubMap(resultMap)
			res.ToolCalls = append(res.ToolCalls, rec)

			rawResult, _ := json.Marshal(resultMap)
			turnBytes += len(rawResult)
			if turnBytes > a.opts.TurnBudgetBytes {
				return res, fmt.Errorf("%w: tool output pushed turn bytes to %d > %d", ErrBudgetExceeded, turnBytes, a.opts.TurnBudgetBytes)
			}

			a.session.Stage(Message{
				Role:       "tool",
				Name:       tc.Name,
				ToolCallID: tc.ID,
				Content:    string(rawResult),
			})
		}
	}

	return res, fmt.Errorf("%w: exceeded %d steps", ErrMaxSteps, a.opts.MaxSteps)
}

func parseArgsJSON(raw string) (map[string]any, error) {
	s := strings.TrimSpace(raw)
	if s == "" || s == "{}" {
		return map[string]any{}, nil
	}
	var out map[string]any
	if err := json.Unmarshal([]byte(s), &out); err != nil {
		return nil, err
	}
	if out == nil {
		return map[string]any{}, nil
	}
	return out, nil
}
