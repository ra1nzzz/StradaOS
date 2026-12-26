package harness

import (
	"bufio"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"
)

// Message represents one OpenAI-compatible conversation message.
type Message struct {
	Role             string     `json:"role"`
	Content          string     `json:"content,omitempty"`
	ReasoningContent string     `json:"reasoning_content,omitempty"`
	ToolCalls        []ToolCall `json:"tool_calls,omitempty"`
	ToolCallID       string     `json:"tool_call_id,omitempty"`
	Name             string     `json:"name,omitempty"`
	CreatedAt        time.Time  `json:"created_at"`
}

// ToolCall represents a single model-issued function call.
type ToolCall struct {
	ID        string `json:"id"`
	Name      string `json:"name"`
	Arguments string `json:"arguments"`
}

// Event captures a structured runtime event emitted during a turn.
type Event struct {
	Type      string         `json:"type"` // text, reasoning, tool_start, tool_end, approval
	Content   string         `json:"content,omitempty"`
	ToolName  string         `json:"tool_name,omitempty"`
	CallID    string         `json:"call_id,omitempty"`
	Args      map[string]any `json:"args,omitempty"`
	Result    map[string]any `json:"result,omitempty"`
	Approved  *bool          `json:"approved,omitempty"`
	Err       string         `json:"error,omitempty"`
	Timestamp time.Time      `json:"timestamp"`
}

const redactedToken = "[REDACTED]"

var (
	reBearerHeader = regexp.MustCompile(`(?i)\bbearer\s+[A-Za-z0-9\-._~+/]+=*`)
	reOpenAIKey    = regexp.MustCompile(`\bsk-[A-Za-z0-9_\-]{12,}`)
	reArkKey       = regexp.MustCompile(`\bark-[A-Za-z0-9_\-]{12,}`)
	reKeyValueAuth = regexp.MustCompile(`(?i)(api[_-]?key|access[_-]?token|auth[_-]?token|bridge[_-]?token|secret|password|authorization)(\s*[:=]\s*["']?)([A-Za-z0-9\-._~+/=]{8,})(["']?)`)
)

// SecretScrubber masks known runtime secrets and common API-key patterns.
type SecretScrubber struct {
	mu      sync.RWMutex
	secrets []string
}

// NewSecretScrubber creates an empty scrubber ready to register runtime secrets.
func NewSecretScrubber() *SecretScrubber {
	return &SecretScrubber{}
}

// Register adds a literal secret value (at least 6 chars) to be redacted.
func (sc *SecretScrubber) Register(secret string) {
	s := strings.TrimSpace(secret)
	if len(s) < 6 {
		return
	}
	sc.mu.Lock()
	defer sc.mu.Unlock()
	for _, existing := range sc.secrets {
		if existing == s {
			return
		}
	}
	sc.secrets = append(sc.secrets, s)
}

// Scrub redacts registered literals and credential patterns from s.
func (sc *SecretScrubber) Scrub(s string) string {
	if s == "" {
		return s
	}
	out := s
	if sc != nil {
		sc.mu.RLock()
		for _, secret := range sc.secrets {
			out = strings.ReplaceAll(out, secret, redactedToken)
		}
		sc.mu.RUnlock()
	}
	out = reBearerHeader.ReplaceAllString(out, "Bearer "+redactedToken)
	out = reOpenAIKey.ReplaceAllString(out, redactedToken)
	out = reArkKey.ReplaceAllString(out, redactedToken)
	out = reKeyValueAuth.ReplaceAllStringFunc(out, func(match string) string {
		parts := reKeyValueAuth.FindStringSubmatch(match)
		if len(parts) < 5 {
			return redactedToken
		}
		// Keep key name and quoting intact so structured logs remain readable.
		return parts[1] + parts[2] + redactedToken + parts[4]
	})
	return out
}

// ScrubAny recursively redacts strings inside maps and slices.
func (sc *SecretScrubber) ScrubAny(v any) any {
	switch x := v.(type) {
	case string:
		return sc.Scrub(x)
	case map[string]any:
		if x == nil {
			return nil
		}
		cp := make(map[string]any, len(x))
		for k, val := range x {
			lk := strings.ToLower(k)
			if isSensitiveKey(lk) {
				cp[k] = redactedToken
			} else {
				cp[k] = sc.ScrubAny(val)
			}
		}
		return cp
	case []any:
		if x == nil {
			return nil
		}
		cp := make([]any, len(x))
		for i, val := range x {
			cp[i] = sc.ScrubAny(val)
		}
		return cp
	default:
		return v
	}
}

// ScrubMap returns a scrubbed deep copy of m.
func (sc *SecretScrubber) ScrubMap(m map[string]any) map[string]any {
	if m == nil {
		return nil
	}
	return sc.ScrubAny(m).(map[string]any)
}

func isSensitiveKey(lowerKey string) bool {
	switch lowerKey {
	case "api_key", "apikey", "authorization", "auth_token", "bridge_token", "access_token", "secret", "password":
		return true
	default:
		return false
	}
}

// ScrubMessage returns a copy of m with credentials redacted from text, reasoning, and args.
func (sc *SecretScrubber) ScrubMessage(m Message) Message {
	m.Content = sc.Scrub(m.Content)
	m.ReasoningContent = sc.Scrub(m.ReasoningContent)
	if len(m.ToolCalls) > 0 {
		tcs := make([]ToolCall, len(m.ToolCalls))
		for i, tc := range m.ToolCalls {
			tc.Arguments = sc.Scrub(tc.Arguments)
			tcs[i] = tc
		}
		m.ToolCalls = tcs
	}
	return m
}

// ScrubEvent returns a copy of ev with credentials redacted from all string and map fields.
func (sc *SecretScrubber) ScrubEvent(ev Event) Event {
	ev.Content = sc.Scrub(ev.Content)
	ev.Err = sc.Scrub(ev.Err)
	ev.Args = sc.ScrubMap(ev.Args)
	ev.Result = sc.ScrubMap(ev.Result)
	if ev.Approved != nil {
		v := *ev.Approved
		ev.Approved = &v
	}
	return ev
}

// SessionLog stores committed conversation history in memory with optional JSONL persistence.
// Turns are staged before commit so failed turns can be rolled back atomically.
type SessionLog struct {
	mu       sync.Mutex
	id       string
	filePath string
	history  []Message
	staged   []Message
	events   []Event
	inTurn   bool
	scrubber *SecretScrubber
}

// NewSessionLog constructs a SessionLog. If filePath is non-empty, existing JSONL
// records are loaded and future commits append to that file.
func NewSessionLog(sessionID, filePath string) (*SessionLog, error) {
	if strings.TrimSpace(sessionID) == "" {
		sessionID = fmt.Sprintf("session-%d", time.Now().UnixNano())
	}
	s := &SessionLog{
		id:       sessionID,
		filePath: filePath,
		scrubber: NewSecretScrubber(),
	}
	if filePath != "" {
		if err := s.loadFile(); err != nil {
			return nil, err
		}
	}
	return s, nil
}

func (s *SessionLog) loadFile() error {
	f, err := os.Open(s.filePath)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return nil
		}
		return fmt.Errorf("open session log: %w", err)
	}
	defer f.Close()

	scanner := bufio.NewScanner(f)
	scanner.Buffer(make([]byte, 0, 64*1024), 4*1024*1024)
	for scanner.Scan() {
		line := strings.TrimSpace(scanner.Text())
		if line == "" {
			continue
		}
		var msg Message
		if err := json.Unmarshal([]byte(line), &msg); err != nil {
			return fmt.Errorf("parse session log line: %w", err)
		}
		s.history = append(s.history, s.scrubber.ScrubMessage(msg))
	}
	return scanner.Err()
}

// SessionID returns the identifier of this session.
func (s *SessionLog) SessionID() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.id
}

// RegisterSecret registers a runtime credential to scrub from messages and events.
func (s *SessionLog) RegisterSecret(secret string) {
	s.scrubber.Register(secret)
}

// Scrubber exposes the session's SecretScrubber for consistent redaction across layers.
func (s *SessionLog) Scrubber() *SecretScrubber {
	return s.scrubber
}

// BeginTurn opens an uncommitted staging buffer for a new agent turn.
func (s *SessionLog) BeginTurn() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.staged = s.staged[:0]
	s.inTurn = true
	return len(s.history)
}

// Stage appends a scrubbed message to the uncommitted turn buffer.
func (s *SessionLog) Stage(msg Message) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if msg.CreatedAt.IsZero() {
		msg.CreatedAt = time.Now().UTC()
	}
	clean := s.scrubber.ScrubMessage(msg)
	s.staged = append(s.staged, clean)
}

// Rollback discards all staged messages from the active turn without touching history or disk.
func (s *SessionLog) Rollback() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.staged = s.staged[:0]
	s.inTurn = false
}

// Commit persists staged messages (if filePath is configured) and promotes them into history.
func (s *SessionLog) Commit() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if !s.inTurn || len(s.staged) == 0 {
		s.staged = s.staged[:0]
		s.inTurn = false
		return nil
	}
	if s.filePath != "" {
		if err := s.appendFile(s.staged); err != nil {
			// Leave committed history untouched if persistence fails.
			return err
		}
	}
	s.history = append(s.history, s.staged...)
	s.staged = s.staged[:0]
	s.inTurn = false
	return nil
}

func (s *SessionLog) appendFile(msgs []Message) error {
	if err := os.MkdirAll(filepath.Dir(s.filePath), 0o700); err != nil {
		return fmt.Errorf("create session dir: %w", err)
	}
	f, err := os.OpenFile(s.filePath, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o600)
	if err != nil {
		return fmt.Errorf("open session log for append: %w", err)
	}
	defer f.Close()

	w := bufio.NewWriter(f)
	for _, msg := range msgs {
		b, err := json.Marshal(msg)
		if err != nil {
			return fmt.Errorf("marshal session message: %w", err)
		}
		if _, err := w.Write(b); err != nil {
			return fmt.Errorf("write session message: %w", err)
		}
		if err := w.WriteByte('\n'); err != nil {
			return fmt.Errorf("write session newline: %w", err)
		}
	}
	if err := w.Flush(); err != nil {
		return fmt.Errorf("flush session log: %w", err)
	}
	return f.Sync()
}

// AppendEvent scrubs and stores a structured event for observability.
func (s *SessionLog) AppendEvent(ev Event) Event {
	s.mu.Lock()
	defer s.mu.Unlock()
	if ev.Timestamp.IsZero() {
		ev.Timestamp = time.Now().UTC()
	}
	clean := s.scrubber.ScrubEvent(ev)
	s.events = append(s.events, clean)
	return clean
}

// History returns a deep copy of all committed messages.
func (s *SessionLog) History() []Message {
	s.mu.Lock()
	defer s.mu.Unlock()
	return cloneMessages(s.history)
}

// Conversation returns committed messages followed by any staged messages for prompt building.
func (s *SessionLog) Conversation() []Message {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := make([]Message, 0, len(s.history)+len(s.staged))
	out = append(out, cloneMessages(s.history)...)
	out = append(out, cloneMessages(s.staged)...)
	return out
}

// Events returns a copy of recorded events.
func (s *SessionLog) Events() []Event {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := make([]Event, len(s.events))
	for i, ev := range s.events {
		out[i] = s.scrubber.ScrubEvent(ev)
	}
	return out
}

// HistoryBytes returns the approximate serialized byte size of committed history.
func (s *SessionLog) HistoryBytes() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return messagesSizeBytes(s.history)
}

// StagedBytes returns the approximate serialized byte size of staged messages.
func (s *SessionLog) StagedBytes() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return messagesSizeBytes(s.staged)
}

// Reset clears committed history, staged messages, events, and truncates the JSONL file.
func (s *SessionLog) Reset() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.history = nil
	s.staged = nil
	s.events = nil
	s.inTurn = false
	if s.filePath != "" {
		if err := os.Remove(s.filePath); err != nil && !errors.Is(err, os.ErrNotExist) {
			return fmt.Errorf("remove session log: %w", err)
		}
	}
	return nil
}

func cloneMessages(in []Message) []Message {
	if len(in) == 0 {
		return nil
	}
	out := make([]Message, len(in))
	for i, m := range in {
		if len(m.ToolCalls) > 0 {
			tcs := make([]ToolCall, len(m.ToolCalls))
			copy(tcs, m.ToolCalls)
			m.ToolCalls = tcs
		}
		out[i] = m
	}
	return out
}

func messagesSizeBytes(msgs []Message) int {
	total := 0
	for _, m := range msgs {
		b, err := json.Marshal(m)
		if err != nil {
			total += len(m.Content) + len(m.ReasoningContent)
			continue
		}
		total += len(b)
	}
	return total
}
