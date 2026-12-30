package com.stradaos.hanspace;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * DeepSeek 鲸鱼娘（大肥鱼）纯 Java 驱动引擎 (HanSpace 2.1)。
 * - 解析闭式阻尼谐振子弹簧（大步长无条件稳定）与根→梢两级随动滞后。
 * - 中文拼音前瞻 120ms 口型时间线（b/p/m 双唇优先闭合钳制 + 四参数滤波）与发声前吸气。
 * - 离散人类眼跳（400–1400ms 凝视保持 + 70ms 三次缓动微跳变）。
 * 零 android.* 依赖；严格遵循 Java 8 / minSdk 16 语法（无 lambda、无 java.time、无 Float.isFinite）。
 */
public final class WhaleAvatarEngine {

    public enum AvatarState {
        IDLE,
        LISTENING,
        THINKING,
        SPEAKING,
        WORKING,
        WAITING,
        SUCCESS,
        ERROR
    }

    public enum ExpressionKind {
        NEUTRAL,
        SMILE,
        HAPPY,
        SHY_TSUNDERE,
        THINKING_UP,
        SURPRISED,
        SLEEPY,
        ALERT
    }

    public enum AttentionTarget {
        USER,
        MAP_CENTER,
        MUSIC_RIGHT,
        THINK_UP,
        CUSTOM
    }

    /** 单帧不可变渲染快照 */
    public static final class FrameState {
        public final AvatarState state;
        public final ExpressionKind expression;
        public final float timeSec;
        public final float headPitch;
        public final float headYaw;
        public final float headRoll;
        public final float breathScale;
        public final float blinkClose;
        public final float gazeX;
        public final float gazeY;
        public final float smile;
        public final float eyeWide;
        public final float blush;
        public final float browTilt;
        public final float mouthOpen;
        public final float voiceEnergy;
        public final float ahogeAngle;
        public final float hairSway;
        public final float tailWag;
        public final float auraPulse;
        public final String ambientBubbleText;
        // HanSpace 2.1 扩展字段
        public final float mouthWidth;
        public final float mouthRound;
        public final float mouthPinch;
        public final float inhaleLift;
        public final float hairTipSway;
        public final float tailTipWag;
        public final boolean saccadeActive;

        /** 原有 21 参构造函数（向后兼容重载）。 */
        public FrameState(AvatarState state, ExpressionKind expression, float timeSec,
                          float headPitch, float headYaw, float headRoll,
                          float breathScale, float blinkClose,
                          float gazeX, float gazeY,
                          float smile, float eyeWide, float blush, float browTilt,
                          float mouthOpen, float voiceEnergy,
                          float ahogeAngle, float hairSway, float tailWag,
                          float auraPulse, String ambientBubbleText) {
            this(state, expression, timeSec,
                headPitch, headYaw, headRoll,
                breathScale, blinkClose,
                gazeX, gazeY,
                smile, eyeWide, blush, browTilt,
                mouthOpen, voiceEnergy,
                ahogeAngle, hairSway, tailWag,
                auraPulse, ambientBubbleText,
                0.5f, 0.15f, 0.0f, 0.0f,
                hairSway, tailWag, false);
        }

        /** 完整 28 参构造函数。 */
        public FrameState(AvatarState state, ExpressionKind expression, float timeSec,
                          float headPitch, float headYaw, float headRoll,
                          float breathScale, float blinkClose,
                          float gazeX, float gazeY,
                          float smile, float eyeWide, float blush, float browTilt,
                          float mouthOpen, float voiceEnergy,
                          float ahogeAngle, float hairSway, float tailWag,
                          float auraPulse, String ambientBubbleText,
                          float mouthWidth, float mouthRound, float mouthPinch,
                          float inhaleLift, float hairTipSway, float tailTipWag,
                          boolean saccadeActive) {
            this.state = state != null ? state : AvatarState.IDLE;
            this.expression = expression != null ? expression : ExpressionKind.NEUTRAL;
            this.timeSec = timeSec;
            this.headPitch = headPitch;
            this.headYaw = headYaw;
            this.headRoll = headRoll;
            this.breathScale = breathScale;
            this.blinkClose = blinkClose;
            this.gazeX = gazeX;
            this.gazeY = gazeY;
            this.smile = smile;
            this.eyeWide = eyeWide;
            this.blush = blush;
            this.browTilt = browTilt;
            this.mouthOpen = mouthOpen;
            this.voiceEnergy = voiceEnergy;
            this.ahogeAngle = ahogeAngle;
            this.hairSway = hairSway;
            this.tailWag = tailWag;
            this.auraPulse = auraPulse;
            this.ambientBubbleText = ambientBubbleText != null ? ambientBubbleText : "";
            this.mouthWidth = mouthWidth;
            this.mouthRound = mouthRound;
            this.mouthPinch = mouthPinch;
            this.inhaleLift = inhaleLift;
            this.hairTipSway = hairTipSway;
            this.tailTipWag = tailTipWag;
            this.saccadeActive = saccadeActive;
        }
    }

    /** 解析闭式阻尼谐振子弹簧（无条件稳定，支持欠阻尼 / 临界阻尼 / 过阻尼）。 */
    static final class SpringOscillator {
        private final float stiffness;
        private final float damping;
        private float value;
        private float velocity;

        SpringOscillator(float stiffness, float damping) {
            this.stiffness = Math.max(0.001f, stiffness);
            this.damping = Math.max(0.0f, damping);
        }

        SpringOscillator(float stiffness, float damping, float initialValue) {
            this(stiffness, damping);
            this.value = initialValue;
        }

        void impulse(float dv) {
            if (isFinite(dv)) {
                this.velocity += dv;
            }
        }

        void reset(float v) {
            this.value = isFinite(v) ? v : 0.0f;
            this.velocity = 0.0f;
        }

        float update(float target, float dtSec) {
            float tgt = isFinite(target) ? target : this.value;
            if (!isFinite(dtSec) || dtSec <= 0.0f) {
                return this.value;
            }
            double dt = dtSec;
            double x0 = this.value - tgt;
            double v0 = this.velocity;
            double omega0 = Math.sqrt(this.stiffness);
            double zeta = this.damping / (2.0 * omega0);

            double x;
            double v;
            if (Math.abs(zeta - 1.0) < 1e-3) {
                // 临界阻尼
                double e = Math.exp(-omega0 * dt);
                double c2 = v0 + omega0 * x0;
                x = e * (x0 + c2 * dt);
                v = e * (c2 - omega0 * (x0 + c2 * dt));
            } else if (zeta < 1.0) {
                // 欠阻尼
                double omegaD = omega0 * Math.sqrt(1.0 - zeta * zeta);
                double e = Math.exp(-zeta * omega0 * dt);
                double c1 = x0;
                double c2 = (v0 + zeta * omega0 * x0) / omegaD;
                double cos = Math.cos(omegaD * dt);
                double sin = Math.sin(omegaD * dt);
                x = e * (c1 * cos + c2 * sin);
                v = e * ((-zeta * omega0 * c1 + omegaD * c2) * cos
                    + (-zeta * omega0 * c2 - omegaD * c1) * sin);
            } else {
                // 过阻尼：使用双衰减指数（数学等价于 cosh/sinh，且大 dt 下无溢出）
                double s = Math.sqrt(zeta * zeta - 1.0);
                double r1 = -omega0 * (zeta - s);
                double r2 = -omega0 * (zeta + s);
                double c1 = (v0 - r2 * x0) / (r1 - r2);
                double c2 = x0 - c1;
                double e1 = Math.exp(r1 * dt);
                double e2 = Math.exp(r2 * dt);
                x = c1 * e1 + c2 * e2;
                v = c1 * r1 * e1 + c2 * r2 * e2;
            }

            double nextVal = tgt + x;
            if (!isFinite((float) nextVal) || !isFinite((float) v)) {
                this.value = tgt;
                this.velocity = 0.0f;
            } else {
                this.value = (float) nextVal;
                this.velocity = (float) v;
            }
            return this.value;
        }

        float getValue() {
            return value;
        }
    }

    /** 二阶临界阻尼标量滤波器（用于四参数口型平滑）。 */
    static final class CriticallyDampedFilter {
        private final SpringOscillator spring;

        CriticallyDampedFilter(float omega, float initialValue) {
            float k = omega * omega;
            float c = 2.0f * omega;
            this.spring = new SpringOscillator(k, c, initialValue);
        }

        float update(float target, float dtSec) {
            return spring.update(target, dtSec);
        }

        float getValue() {
            return spring.getValue();
        }
    }

    private static final class ExpressionTarget {
        final float smile;
        final float eyeWide;
        final float blush;
        final float browTilt;
        final float gazeOffX;
        final float gazeOffY;

        ExpressionTarget(float smile, float eyeWide, float blush, float browTilt,
                         float gazeOffX, float gazeOffY) {
            this.smile = smile;
            this.eyeWide = eyeWide;
            this.blush = blush;
            this.browTilt = browTilt;
            this.gazeOffX = gazeOffX;
            this.gazeOffY = gazeOffY;
        }
    }

    /** 双通道表情混合引擎（后端表情 6s 新鲜度窗口 + 意图表情 + 强度加权平滑插值） */
    static final class ExpressionEngine {
        static final long BACKEND_FRESHNESS_MS = 6000L;

        private ExpressionKind backendExpr = ExpressionKind.NEUTRAL;
        private float backendIntensity = 0.0f;
        private long backendSetAtMs = -1L;

        private ExpressionKind intentExpr = ExpressionKind.NEUTRAL;
        private float intentIntensity = 0.6f;

        private ExpressionKind tapExpr = null;
        private float tapIntensity = 0.9f;
        private long tapUntilMs = -1L;

        private ExpressionKind currentKind = ExpressionKind.NEUTRAL;
        private float smile = 0.28f;
        private float eyeWide = 0.0f;
        private float blush = 0.18f;
        private float browTilt = 0.0f;
        private float gazeOffX = 0.0f;
        private float gazeOffY = 0.0f;

        void setBackendExpression(ExpressionKind kind, float intensity, long nowMs) {
            this.backendExpr = kind != null ? kind : ExpressionKind.NEUTRAL;
            this.backendIntensity = clamp(intensity, 0.0f, 1.0f);
            this.backendSetAtMs = nowMs;
        }

        void setIntentExpression(ExpressionKind kind, float intensity) {
            this.intentExpr = kind != null ? kind : ExpressionKind.NEUTRAL;
            this.intentIntensity = clamp(intensity, 0.0f, 1.0f);
        }

        void setTapExpression(ExpressionKind kind, float intensity, long nowMs, long durationMs) {
            this.tapExpr = kind;
            this.tapIntensity = clamp(intensity, 0.0f, 1.0f);
            this.tapUntilMs = nowMs >= 0L ? nowMs + durationMs : -1L;
        }

        void update(float dtSec, long nowMs) {
            boolean tapActive = tapExpr != null && (tapUntilMs < 0L || nowMs < tapUntilMs);
            boolean backendFresh = backendSetAtMs >= 0L && nowMs >= backendSetAtMs
                && (nowMs - backendSetAtMs) <= BACKEND_FRESHNESS_MS;

            ExpressionKind desired;
            float intensity;
            if (tapActive) {
                desired = tapExpr;
                intensity = tapIntensity;
            } else if (backendFresh) {
                desired = backendExpr;
                intensity = backendIntensity;
            } else {
                tapExpr = null;
                desired = intentExpr;
                intensity = intentIntensity;
            }
            currentKind = desired;
            ExpressionTarget t = targetFor(desired);
            float tau = 0.350f * (1.0f + 0.5f * intensity);
            float alpha = clamp((float) (1.0 - Math.exp(-Math.max(0.0f, dtSec) / tau)), 0.0f, 1.0f);
            float w = 0.35f + 0.65f * intensity;
            ExpressionTarget base = targetFor(ExpressionKind.NEUTRAL);

            smile = lerp(smile, lerp(base.smile, t.smile, w), alpha);
            eyeWide = lerp(eyeWide, lerp(base.eyeWide, t.eyeWide, w), alpha);
            blush = lerp(blush, lerp(base.blush, t.blush, w), alpha);
            browTilt = lerp(browTilt, lerp(base.browTilt, t.browTilt, w), alpha);
            gazeOffX = lerp(gazeOffX, t.gazeOffX * w, alpha);
            gazeOffY = lerp(gazeOffY, t.gazeOffY * w, alpha);
        }

        ExpressionKind getCurrentKind() { return currentKind; }
        float getSmile() { return smile; }
        float getEyeWide() { return clamp(eyeWide, -0.25f, 0.35f); }
        float getBlush() { return clamp(blush, 0.0f, 1.0f); }
        float getBrowTilt() { return clamp(browTilt, -1.0f, 1.0f); }
        float getGazeOffX() { return gazeOffX; }
        float getGazeOffY() { return gazeOffY; }
    }

    /** 多谐波李萨如头部微动作与自然呼吸曲线 */
    static final class MicroMotionEngine {
        float pitch;
        float yaw;
        float roll;
        float breathScale = 1.0f;

        void update(float tSec, AvatarState state) {
            float amp = state == AvatarState.SPEAKING ? 1.25f
                : state == AvatarState.LISTENING ? 0.9f
                : state == AvatarState.THINKING ? 1.1f
                : state == AvatarState.WAITING ? 0.7f : 1.0f;
            float p0 = 0.21f * (7.3f + 0 * 2.1f);
            float p1 = 0.37f * (7.3f + 1 * 2.1f);
            float p2 = 0.16f * (7.3f + 2 * 2.1f);
            float p3 = 0.29f * (7.3f + 3 * 2.1f);
            pitch = amp * (0.55f * (float) Math.sin(tSec * 0.72 + p0)
                + 0.25f * (float) Math.sin(tSec * 1.41 + p1));
            yaw = amp * (0.65f * (float) Math.sin(tSec * 0.53 + p1)
                + 0.25f * (float) Math.sin(tSec * 1.19 + p2));
            roll = amp * (0.60f * (float) Math.sin(tSec * 0.44 + p2)
                + 0.22f * (float) Math.sin(tSec * 0.98 + p3));
            breathScale = 1.0f + 0.014f * (float) Math.sin(2.0 * Math.PI * 0.24 * tSec);
        }
    }

    /** 指数分布随机眨眼 + 18% 双眨眼 + 0.15s 缓入缓出闭合曲线 */
    static final class BlinkController {
        static final float MEAN_INTERVAL_SEC = 3.8f;
        static final float BLINK_DURATION_SEC = 0.15f;
        static final float DOUBLE_BLINK_CHANCE = 0.18f;
        static final float DOUBLE_BLINK_GAP_SEC = 0.10f;

        private final Random rng;
        private float timeUntilNext = 2.4f;
        private boolean blinking = false;
        private float blinkElapsed = 0.0f;
        private boolean pendingSecondBlink = false;
        private float closeAmount = 0.0f;

        BlinkController(Random rng) {
            this.rng = rng != null ? rng : new Random();
            this.timeUntilNext = sampleInterval(AvatarState.IDLE);
        }

        private float sampleInterval(AvatarState state) {
            float mult = state == AvatarState.LISTENING ? 0.8f
                : state == AvatarState.SPEAKING ? 1.2f : 1.0f;
            double u = 1.0 - rng.nextDouble();
            if (u < 1e-4) u = 1e-4;
            double val = -(MEAN_INTERVAL_SEC * mult) * Math.log(u);
            return clamp((float) val, 1.1f, 8.5f);
        }

        float update(float dtSec, AvatarState state) {
            float dt = Math.max(0.0f, dtSec);
            if (!blinking) {
                timeUntilNext -= dt;
                if (timeUntilNext <= 0.0f) {
                    blinking = true;
                    blinkElapsed = 0.0f;
                    if (!pendingSecondBlink && rng.nextFloat() < DOUBLE_BLINK_CHANCE) {
                        pendingSecondBlink = true;
                    }
                }
            }
            if (blinking) {
                blinkElapsed += dt;
                float u = blinkElapsed / BLINK_DURATION_SEC;
                if (u >= 1.0f) {
                    blinking = false;
                    closeAmount = 0.0f;
                    if (pendingSecondBlink) {
                        pendingSecondBlink = false;
                        timeUntilNext = DOUBLE_BLINK_GAP_SEC;
                    } else {
                        timeUntilNext = sampleInterval(state);
                    }
                } else {
                    float tri = u < 0.5f ? (u * 2.0f) : ((1.0f - u) * 2.0f);
                    closeAmount = tri * tri * (3.0f - 2.0f * tri);
                }
            } else {
                closeAmount = 0.0f;
            }
            return closeAmount;
        }
    }

    /** 离散人类眼跳控制器（400–1400ms 凝视保持 + 70ms 三次缓动微跳变）。 */
    static final class SaccadeController {
        static final float MIN_HOLD_SEC = 0.40f;
        static final float MAX_HOLD_SEC = 1.40f;
        static final float JUMP_DURATION_SEC = 0.070f;
        static final float MAX_MICRO_X = 0.28f;
        static final float MAX_MICRO_Y = 0.16f;

        private final Random rng;
        private float holdRemaining = 0.65f;
        private boolean jumping = false;
        private float jumpElapsed = 0.0f;
        private float startX = 0.0f;
        private float startY = 0.0f;
        private float targetX = 0.0f;
        private float targetY = 0.0f;
        private float curX = 0.0f;
        private float curY = 0.0f;
        private float lastBaseX = 0.0f;
        private float lastBaseY = 0.0f;

        SaccadeController(Random rng) {
            this.rng = rng != null ? rng : new Random();
            this.holdRemaining = sampleHold();
        }

        private float sampleHold() {
            return MIN_HOLD_SEC + rng.nextFloat() * (MAX_HOLD_SEC - MIN_HOLD_SEC);
        }

        private void triggerJump(float newTargetX, float newTargetY) {
            startX = curX;
            startY = curY;
            targetX = clamp(newTargetX, -1.0f, 1.0f);
            targetY = clamp(newTargetY, -1.0f, 1.0f);
            jumpElapsed = 0.0f;
            jumping = true;
        }

        void update(float dtSec, float baseX, float baseY) {
            float dt = Math.max(0.0f, dtSec);
            boolean baseMoved = Math.abs(baseX - lastBaseX) > 0.05f || Math.abs(baseY - lastBaseY) > 0.05f;
            lastBaseX = baseX;
            lastBaseY = baseY;

            if (baseMoved) {
                float ox = (rng.nextFloat() * 2.0f - 1.0f) * (MAX_MICRO_X * 0.45f);
                float oy = (rng.nextFloat() * 2.0f - 1.0f) * (MAX_MICRO_Y * 0.45f);
                triggerJump(baseX + ox, baseY + oy);
            } else if (!jumping) {
                holdRemaining -= dt;
                if (holdRemaining <= 0.0f) {
                    float ox = (rng.nextFloat() * 2.0f - 1.0f) * MAX_MICRO_X;
                    float oy = (rng.nextFloat() * 2.0f - 1.0f) * MAX_MICRO_Y;
                    triggerJump(baseX + ox, baseY + oy);
                }
            }

            if (jumping) {
                jumpElapsed += dt;
                float u = clamp(jumpElapsed / JUMP_DURATION_SEC, 0.0f, 1.0f);
                // 三次缓入缓出
                float eased = u < 0.5f ? (4.0f * u * u * u) : (1.0f - (float) Math.pow(-2.0 * u + 2.0, 3.0) / 2.0f);
                curX = lerp(startX, targetX, eased);
                curY = lerp(startY, targetY, eased);
                if (u >= 1.0f) {
                    curX = targetX;
                    curY = targetY;
                    jumping = false;
                    holdRemaining = sampleHold();
                }
            }
        }

        float getX() { return clamp(curX, -1.0f, 1.0f); }
        float getY() { return clamp(curY, -1.0f, 1.0f); }
        boolean isActive() { return jumping; }
    }

    /** 中文拼音前瞻口型时间线 + 音频 RMS 四参数口型引擎 */
    static final class LipSyncEngine {
        static final float EMA_ALPHA = 0.38f;
        static final long ANTICIPATION_MS = 120L;

        private static final String BILABIAL_CHARS =
            "爸把吧八不百白步班半本边变别表病并波博补部怕爬拍排盘旁跑配喷朋皮批片偏平破铺普妈马吗买卖满慢忙猫毛没美门们梦米面民明名摸魔母木目帮包保宝抱报北备倍被比必闭变编便宾兵播泊捕拍牌派盼胖配培赔佩品拼平评婆迫扑普满慢漫芒盲猫毛矛帽貌美每妹门闷蒙猛米密棉免面民敏明命摸模摩磨谋母木目牧";
        private static final String WIDE_IE_CHARS =
            "一以已意衣医艺易异义益亿你地里起几机积基极记季技计系戏西细喜洗习席息奇气期七齐汽器体提题替梯理礼力立丽利历例词次此这着车热色特德得乐可克客和河合核何";
        private static final String ROUND_UO_CHARS =
            "五午武舞物务误无屋吴乌姑故顾古谷股骨胡湖户护互虎呼出初除楚处入如乳书树数术舒输住主注助驻朱珠猪土图突途路录陆鹿露旅女绿多都度独读渡肚我握沃窝波博播破坡婆摸模摩莫末魔口扣后候厚狗够构购头透偷投楼漏流留六陆走奏周洲州手首受售收口";
        private static final String OPEN_A_CHARS =
            "啊阿大打达答他她它拉啦辣哪那拿马妈吗把爸吧发法罚怕爬帕卡咖哈画话化花华划加家佳假架驾价下夏吓厦虾恰洽大肥";
        private static final String PAUSE_CHARS = "，。！？、；： ,.!?;:\t\n\r";

        static final class VisemeSlot {
            final long startMs;
            final long endMs;
            final float open;
            final float width;
            final float round;
            final float pinch;

            VisemeSlot(long startMs, long endMs, float open, float width, float round, float pinch) {
                this.startMs = startMs;
                this.endMs = endMs;
                this.open = open;
                this.width = width;
                this.round = round;
                this.pinch = pinch;
            }
        }

        private float energy = 0.0f;
        private float rmsMouthOpen = 0.0f;
        private float synthPhase = 0.0f;
        private float lastFeedAge = 10.0f;

        private final List<VisemeSlot> timeline = new ArrayList<VisemeSlot>();
        private final CriticallyDampedFilter openFilter = new CriticallyDampedFilter(22.0f, 0.0f);
        private final CriticallyDampedFilter widthFilter = new CriticallyDampedFilter(20.0f, 0.50f);
        private final CriticallyDampedFilter roundFilter = new CriticallyDampedFilter(20.0f, 0.15f);
        private final CriticallyDampedFilter pinchFilter = new CriticallyDampedFilter(28.0f, 0.0f);

        private float mouthOpen = 0.0f;
        private float mouthWidth = 0.50f;
        private float mouthRound = 0.15f;
        private float mouthPinch = 0.0f;

        static float mapRmsToMouth(float rms) {
            float r = clamp(rms, 0.0f, 1.0f);
            if (r <= 0.3f) return (r / 0.3f) * 0.2f;
            if (r <= 0.6f) return 0.2f + ((r - 0.3f) / 0.3f) * 0.3f;
            return 0.5f + ((r - 0.6f) / 0.4f) * 0.3f;
        }

        static VisemeSlot classifyChar(char ch, long startMs) {
            char lower = Character.toLowerCase(ch);
            // 优先匹配双唇闭合音 b/p/m（爸/把/吧/妈/马/吗/怕/爬 等必先闭合）
            if (BILABIAL_CHARS.indexOf(ch) >= 0 || lower == 'b' || lower == 'p' || lower == 'm') {
                return new VisemeSlot(startMs, startMs + (ch < 128 ? 70L : 115L), 0.0f, 0.36f, 0.10f, 0.92f);
            }
            if (PAUSE_CHARS.indexOf(ch) >= 0) {
                return new VisemeSlot(startMs, startMs + 160L, 0.04f, 0.46f, 0.15f, 0.0f);
            }
            if (WIDE_IE_CHARS.indexOf(ch) >= 0 || lower == 'i' || lower == 'e' || lower == 'y') {
                return new VisemeSlot(startMs, startMs + (ch < 128 ? 70L : 120L), 0.32f, 0.85f, 0.08f, 0.0f);
            }
            if (ROUND_UO_CHARS.indexOf(ch) >= 0 || lower == 'u' || lower == 'o' || lower == 'w') {
                return new VisemeSlot(startMs, startMs + (ch < 128 ? 70L : 120L), 0.36f, 0.25f, 0.88f, 0.0f);
            }
            if (OPEN_A_CHARS.indexOf(ch) >= 0 || lower == 'a') {
                return new VisemeSlot(startMs, startMs + (ch < 128 ? 75L : 125L), 0.78f, 0.62f, 0.22f, 0.0f);
            }
            if (ch < 128 && Character.isLetter(lower)) {
                return new VisemeSlot(startMs, startMs + 65L, 0.28f, 0.50f, 0.25f, 0.0f);
            }
            return new VisemeSlot(startMs, startMs + 110L, 0.30f, 0.50f, 0.24f, 0.0f);
        }

        void scheduleSpeechText(String text, long nowMs) {
            timeline.clear();
            if (text == null || text.length() == 0) return;
            long cursor = nowMs;
            for (int i = 0; i < text.length(); i++) {
                VisemeSlot slot = classifyChar(text.charAt(i), cursor);
                timeline.add(slot);
                cursor = slot.endMs;
            }
        }

        void clearSpeechText() {
            timeline.clear();
        }

        boolean hasActiveTimeline(long nowMs) {
            if (timeline.isEmpty()) return false;
            VisemeSlot last = timeline.get(timeline.size() - 1);
            return (nowMs + ANTICIPATION_MS) <= last.endMs;
        }

        private VisemeSlot sampleTimeline(long nowMs) {
            if (timeline.isEmpty()) return null;
            long lookahead = nowMs + ANTICIPATION_MS;
            for (int i = 0; i < timeline.size(); i++) {
                VisemeSlot s = timeline.get(i);
                if (lookahead >= s.startMs && lookahead < s.endMs) {
                    return s;
                }
            }
            VisemeSlot last = timeline.get(timeline.size() - 1);
            if (lookahead >= last.endMs) {
                timeline.clear();
            }
            return null;
        }

        void feedPcm16(byte[] pcm, int len) {
            if (pcm == null || len < 2) return;
            int nBytes = Math.min(len, pcm.length);
            int samples = nBytes / 2;
            if (samples <= 0) return;
            double sumSq = 0.0;
            for (int i = 0; i < samples; i++) {
                int lo = pcm[i * 2] & 0xFF;
                int hi = pcm[i * 2 + 1];
                short s = (short) (lo | (hi << 8));
                float f = s / 32768.0f;
                sumSq += f * f;
            }
            float rms = (float) Math.sqrt(sumSq / samples);
            feedMicEnergy(rms);
        }

        void feedMicEnergy(float rms) {
            float clamped = clamp(rms, 0.0f, 1.0f);
            float mapped = mapRmsToMouth(clamped);
            energy = energy + EMA_ALPHA * (clamped - energy);
            rmsMouthOpen = rmsMouthOpen + EMA_ALPHA * (mapped - rmsMouthOpen);
            lastFeedAge = 0.0f;
        }

        void feedSyntheticSpeech(boolean active, float dtSec) {
            if (!active) return;
            synthPhase += Math.max(0.0f, dtSec);
            float env = 0.45f
                + 0.28f * (float) Math.sin(synthPhase * 11.4)
                + 0.16f * (float) Math.sin(synthPhase * 21.7 + 1.1)
                + 0.11f * (float) Math.sin(synthPhase * 4.3 + 0.4);
            float pause = (float) Math.sin(synthPhase * 2.1 + 0.2);
            float rms = pause < -0.78f ? 0.04f : clamp(env, 0.05f, 0.96f);
            feedMicEnergy(rms);
        }

        void update(float dtSec, long nowMs) {
            lastFeedAge += Math.max(0.0f, dtSec);
            if (lastFeedAge > 0.08f) {
                float factor = (float) Math.exp(-Math.max(0.0f, dtSec) * 10.0);
                energy *= factor;
                rmsMouthOpen *= factor;
                if (energy < 0.002f) energy = 0.0f;
                if (rmsMouthOpen < 0.002f) rmsMouthOpen = 0.0f;
            }

            VisemeSlot slot = sampleTimeline(nowMs);
            float tgtOpen;
            float tgtWidth;
            float tgtRound;
            float tgtPinch;
            if (slot != null) {
                tgtPinch = slot.pinch;
                tgtWidth = slot.width;
                tgtRound = slot.round;
                if (slot.pinch > 0.45f) {
                    // 双唇音强制压闭口型，即使音频 RMS 很高
                    tgtOpen = 0.0f;
                } else {
                    tgtOpen = energy > 0.04f ? Math.max(slot.open * 0.65f, rmsMouthOpen) : slot.open;
                }
            } else {
                tgtPinch = 0.0f;
                tgtOpen = rmsMouthOpen;
                tgtWidth = 0.50f + rmsMouthOpen * 0.14f;
                tgtRound = 0.15f + rmsMouthOpen * 0.25f;
            }

            mouthPinch = clamp(pinchFilter.update(tgtPinch, dtSec), 0.0f, 1.0f);
            mouthWidth = clamp(widthFilter.update(tgtWidth, dtSec), 0.0f, 1.0f);
            mouthRound = clamp(roundFilter.update(tgtRound, dtSec), 0.0f, 1.0f);
            mouthOpen = clamp(openFilter.update(tgtOpen, dtSec), 0.0f, 1.0f);

            // 双唇音闭合硬钳制
            if (mouthPinch > 0.45f && mouthOpen > 0.05f) {
                mouthOpen = 0.05f;
            }
        }

        float getEnergy() { return clamp(energy, 0.0f, 1.0f); }
        float getMouthOpen() { return mouthOpen; }
        float getMouthWidth() { return mouthWidth; }
        float getMouthRound() { return mouthRound; }
        float getMouthPinch() { return mouthPinch; }
    }

    private static final String[] TAP_BUBBLES = {
        "呜哇！别戳大肥鱼啦…不对，我才不胖！",
        "主人，我在听呢～",
        "今晚要不要来碗热腾腾的白米饭呀？",
        "导航和车控交给我，绝对靠谱！",
        "咕嘟咕嘟…小鲸鱼正在守护副驾～",
        "再戳我尾巴就要甩水花啦！"
    };

    private static final long BUBBLE_DURATION_MS = 4000L;
    private static final long TAP_MOOD_DURATION_MS = 3800L;
    private static final float INHALE_RISE_SEC = 0.120f;
    private static final float INHALE_RELEASE_SEC = 0.160f;

    private final ExpressionEngine expressionEngine = new ExpressionEngine();
    private final MicroMotionEngine microMotion = new MicroMotionEngine();
    private final BlinkController blinkController;
    private final SaccadeController saccadeController;
    private final LipSyncEngine lipSync = new LipSyncEngine();

    private final SpringOscillator ahogeSpring = new SpringOscillator(54.0f, 4.8f);
    private final SpringOscillator hairSpring = new SpringOscillator(24.0f, 4.2f);
    private final SpringOscillator hairTipSpring = new SpringOscillator(13.5f, 2.8f);
    private final SpringOscillator tailSpring = new SpringOscillator(20.0f, 3.2f);
    private final SpringOscillator tailTipSpring = new SpringOscillator(11.5f, 2.4f);

    private AvatarState state = AvatarState.IDLE;
    private AttentionTarget attention = AttentionTarget.USER;
    private float customGazeX = 0.0f;
    private float customGazeY = 0.0f;
    private float vehicleSpeedKmh = 0.0f;
    private float timeSec = 0.0f;
    private float auraPulse = 0.0f;
    private boolean syntheticSpeaking = false;

    private boolean inhaleActive = false;
    private float inhaleElapsed = 0.0f;
    private float inhaleLift = 0.0f;

    private int tapIndex = 0;
    private String bubbleText = "";
    private long bubbleExpireMs = 0L;
    private boolean bubbleNeedsAnchor = false;
    private FrameState lastFrame;

    public WhaleAvatarEngine() {
        this(new Random());
    }

    public WhaleAvatarEngine(Random rng) {
        Random shared = rng != null ? rng : new Random();
        this.blinkController = new BlinkController(shared);
        this.saccadeController = new SaccadeController(shared);
        this.lastFrame = new FrameState(
            AvatarState.IDLE, ExpressionKind.NEUTRAL, 0.0f,
            0.0f, 0.0f, 0.0f,
            1.0f, 0.0f,
            0.0f, 0.0f,
            0.28f, 0.0f, 0.18f, 0.0f,
            0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, "",
            0.5f, 0.15f, 0.0f, 0.0f,
            0.0f, 0.0f, false
        );
    }

    private void triggerPreSpeechInhale() {
        inhaleActive = true;
        inhaleElapsed = 0.0f;
    }

    public synchronized void setState(AvatarState s) {
        AvatarState next = s != null ? s : AvatarState.IDLE;
        if (next == this.state) return;
        AvatarState prev = this.state;
        this.state = next;
        switch (next) {
            case LISTENING:
                expressionEngine.setIntentExpression(ExpressionKind.SMILE, 0.85f);
                ahogeSpring.impulse(3.2f);
                tailSpring.impulse(2.0f);
                break;
            case THINKING:
                expressionEngine.setIntentExpression(ExpressionKind.THINKING_UP, 0.90f);
                ahogeSpring.impulse(-2.2f);
                break;
            case SPEAKING:
                expressionEngine.setIntentExpression(ExpressionKind.SMILE, 0.78f);
                tailSpring.impulse(1.8f);
                if (prev != AvatarState.SPEAKING) {
                    triggerPreSpeechInhale();
                }
                break;
            case WORKING:
                expressionEngine.setIntentExpression(ExpressionKind.NEUTRAL, 0.65f);
                ahogeSpring.impulse(2.0f);
                break;
            case WAITING:
                expressionEngine.setIntentExpression(ExpressionKind.SURPRISED, 0.75f);
                ahogeSpring.impulse(4.0f);
                break;
            case SUCCESS:
                expressionEngine.setIntentExpression(ExpressionKind.HAPPY, 1.0f);
                ahogeSpring.impulse(5.0f);
                tailSpring.impulse(4.2f);
                break;
            case ERROR:
                expressionEngine.setIntentExpression(ExpressionKind.ALERT, 0.95f);
                hairSpring.impulse(-3.0f);
                break;
            case IDLE:
            default:
                expressionEngine.setIntentExpression(ExpressionKind.NEUTRAL, 0.55f);
                break;
        }
    }

    public synchronized AvatarState getState() {
        return state;
    }

    public synchronized void setAttention(AttentionTarget target) {
        this.attention = target != null ? target : AttentionTarget.USER;
    }

    public synchronized void setCustomAttention(float gx, float gy) {
        this.attention = AttentionTarget.CUSTOM;
        this.customGazeX = clamp(gx, -1.0f, 1.0f);
        this.customGazeY = clamp(gy, -1.0f, 1.0f);
    }

    public synchronized void setVehicleSpeedKmh(float kmh) {
        this.vehicleSpeedKmh = clamp(isFinite(kmh) ? kmh : 0.0f, 0.0f, 220.0f);
    }

    public synchronized void setBackendExpression(ExpressionKind kind, float intensity, long nowMs) {
        expressionEngine.setBackendExpression(kind, intensity, nowMs);
    }

    public synchronized void setIntentExpression(ExpressionKind kind, float intensity) {
        expressionEngine.setIntentExpression(kind, intensity);
    }

    public synchronized void scheduleSpeechText(String text, long nowMs) {
        boolean wasSilent = !lipSync.hasActiveTimeline(nowMs) && lipSync.getEnergy() < 0.05f;
        lipSync.scheduleSpeechText(text, nowMs);
        if (wasSilent && text != null && text.length() > 0) {
            triggerPreSpeechInhale();
        }
    }

    public synchronized void clearSpeechText() {
        lipSync.clearSpeechText();
    }

    public synchronized void feedPcm16(byte[] pcm, int len) {
        lipSync.feedPcm16(pcm, len);
    }

    public synchronized void feedMicEnergy(float rms) {
        lipSync.feedMicEnergy(rms);
    }

    public synchronized void feedSyntheticSpeech(boolean active, float dt) {
        syntheticSpeaking = active;
        if (active) {
            lipSync.feedSyntheticSpeech(true, dt);
        }
    }

    public synchronized String onUserTap(float nx, float ny) {
        return onUserTap(nx, ny, System.currentTimeMillis());
    }

    public synchronized String onUserTap(float nx, float ny, long nowMs) {
        String text = TAP_BUBBLES[tapIndex % TAP_BUBBLES.length];
        boolean shy = (tapIndex % 2 == 0) || (ny < 0.42f && Math.abs(nx - 0.5f) < 0.25f);
        tapIndex++;
        expressionEngine.setTapExpression(shy ? ExpressionKind.SHY_TSUNDERE : ExpressionKind.HAPPY,
            1.0f, nowMs, TAP_MOOD_DURATION_MS);
        float side = nx < 0.5f ? 1.0f : -1.0f;
        ahogeSpring.impulse(side * 6.5f);
        hairSpring.impulse(side * 3.8f);
        tailSpring.impulse(side * 7.2f);
        bubbleText = text;
        if (nowMs > 0L) {
            bubbleExpireMs = nowMs + BUBBLE_DURATION_MS;
            bubbleNeedsAnchor = false;
        } else {
            bubbleExpireMs = 0L;
            bubbleNeedsAnchor = true;
        }
        return text;
    }

    public synchronized String getBubbleText(long nowMs) {
        if (bubbleText.length() == 0) return "";
        if (bubbleNeedsAnchor) return bubbleText;
        if (nowMs > bubbleExpireMs) {
            bubbleText = "";
            return "";
        }
        return bubbleText;
    }

    public synchronized FrameState getLastFrame() {
        return lastFrame;
    }

    public synchronized FrameState update(float dtSec, long nowMs) {
        float dt = isFinite(dtSec) ? clamp(dtSec, 0.0f, 2.0f) : 0.016f;
        timeSec += dt;

        if (bubbleNeedsAnchor && nowMs > 0L) {
            bubbleExpireMs = nowMs + BUBBLE_DURATION_MS;
            bubbleNeedsAnchor = false;
        }

        if (syntheticSpeaking) {
            lipSync.feedSyntheticSpeech(true, Math.min(dt, 0.1f));
        }
        lipSync.update(dt, nowMs);

        // 发声前吸气脉冲（~120ms 上抬 + ~160ms 释放）
        if (inhaleActive) {
            inhaleElapsed += dt;
            if (inhaleElapsed < INHALE_RISE_SEC) {
                float u = inhaleElapsed / INHALE_RISE_SEC;
                inhaleLift = u * u * (3.0f - 2.0f * u);
            } else if (inhaleElapsed < INHALE_RISE_SEC + INHALE_RELEASE_SEC) {
                float u = (inhaleElapsed - INHALE_RISE_SEC) / INHALE_RELEASE_SEC;
                float r = 1.0f - u;
                inhaleLift = r * r * (3.0f - 2.0f * r);
            } else {
                inhaleLift = 0.0f;
                inhaleActive = false;
            }
        } else {
            inhaleLift = 0.0f;
        }

        expressionEngine.update(Math.min(dt, 0.25f), nowMs);
        microMotion.update(timeSec, state);
        float blinkClose = blinkController.update(Math.min(dt, 0.15f), state);

        // 注视点目标 + 离散人类眼跳
        float baseGx;
        float baseGy;
        if (state == AvatarState.THINKING) {
            baseGx = 0.35f;
            baseGy = -0.45f;
        } else {
            switch (attention) {
                case MAP_CENTER:
                    baseGx = -0.45f;
                    baseGy = 0.08f;
                    break;
                case MUSIC_RIGHT:
                    baseGx = 0.50f;
                    baseGy = 0.06f;
                    break;
                case THINK_UP:
                    baseGx = 0.32f;
                    baseGy = -0.42f;
                    break;
                case CUSTOM:
                    baseGx = customGazeX;
                    baseGy = customGazeY;
                    break;
                case USER:
                default:
                    baseGx = 0.0f;
                    baseGy = 0.0f;
                    break;
            }
        }
        baseGx = clamp(baseGx + expressionEngine.getGazeOffX(), -1.0f, 1.0f);
        baseGy = clamp(baseGy + expressionEngine.getGazeOffY(), -1.0f, 1.0f);
        saccadeController.update(Math.min(dt, 0.1f), baseGx, baseGy);

        float voiceEnergy = lipSync.getEnergy();
        float speedFactor = 1.0f + clamp(vehicleSpeedKmh / 120.0f, 0.0f, 1.0f) * 0.45f;
        float breathWithInhale = microMotion.breathScale + inhaleLift * 0.018f;
        float breathWave = breathWithInhale - 1.0f;

        float ahogeTarget = (float) Math.sin(timeSec * 1.45) * 0.10f + breathWave * 4.5f
            + voiceEnergy * 0.22f;
        float hairTarget = (float) Math.sin(timeSec * 0.92 + 0.6) * (0.14f * speedFactor)
            + microMotion.roll * 0.08f;
        float tailSpeed = state == AvatarState.SUCCESS ? 2.8f
            : state == AvatarState.SPEAKING ? 2.1f
            : state == AvatarState.LISTENING ? 1.8f : 1.15f;
        float tailAmp = state == AvatarState.SUCCESS ? 0.55f
            : state == AvatarState.SPEAKING ? 0.36f
            : state == AvatarState.LISTENING ? 0.30f : 0.22f * speedFactor;
        float tailTarget = (float) Math.sin(timeSec * tailSpeed) * (tailAmp + voiceEnergy * 0.16f);

        // 两级根→梢耦合随动滞后
        float ahogeAngle = ahogeSpring.update(ahogeTarget, dt);
        float hairSway = hairSpring.update(hairTarget, dt);
        float hairTipSway = hairTipSpring.update(hairSway, dt);
        float tailWag = tailSpring.update(tailTarget, dt);
        float tailTipWag = tailTipSpring.update(tailWag, dt);

        float pulseFreq = state == AvatarState.LISTENING ? 3.2f
            : state == AvatarState.SPEAKING ? 4.4f
            : state == AvatarState.THINKING ? 2.4f
            : state == AvatarState.ERROR ? 5.0f : 1.1f;
        auraPulse = 0.5f + 0.5f * (float) Math.sin(timeSec * pulseFreq);

        String bubble = getBubbleText(nowMs);
        lastFrame = new FrameState(
            state,
            expressionEngine.getCurrentKind(),
            timeSec,
            microMotion.pitch,
            microMotion.yaw,
            microMotion.roll,
            breathWithInhale,
            blinkClose,
            saccadeController.getX(),
            saccadeController.getY(),
            expressionEngine.getSmile(),
            expressionEngine.getEyeWide(),
            expressionEngine.getBlush(),
            expressionEngine.getBrowTilt(),
            lipSync.getMouthOpen(),
            voiceEnergy,
            ahogeAngle,
            hairSway,
            tailWag,
            auraPulse,
            bubble,
            lipSync.getMouthWidth(),
            lipSync.getMouthRound(),
            lipSync.getMouthPinch(),
            inhaleLift,
            hairTipSway,
            tailTipWag,
            saccadeController.isActive()
        );
        return lastFrame;
    }

    private static ExpressionTarget targetFor(ExpressionKind kind) {
        if (kind == null) kind = ExpressionKind.NEUTRAL;
        switch (kind) {
            case SMILE:
                return new ExpressionTarget(0.72f, 0.06f, 0.34f, 0.12f, 0.0f, 0.0f);
            case HAPPY:
                return new ExpressionTarget(1.00f, 0.14f, 0.52f, 0.24f, 0.0f, -0.05f);
            case SHY_TSUNDERE:
                return new ExpressionTarget(0.18f, -0.08f, 0.96f, -0.58f, -0.25f, 0.08f);
            case THINKING_UP:
                return new ExpressionTarget(0.16f, 0.08f, 0.18f, 0.30f, 0.30f, -0.40f);
            case SURPRISED:
                return new ExpressionTarget(0.10f, 0.35f, 0.38f, 0.62f, 0.0f, -0.10f);
            case SLEEPY:
                return new ExpressionTarget(0.24f, -0.25f, 0.22f, -0.18f, 0.0f, 0.22f);
            case ALERT:
                return new ExpressionTarget(0.05f, 0.26f, 0.10f, -0.48f, 0.0f, 0.0f);
            case NEUTRAL:
            default:
                return new ExpressionTarget(0.28f, 0.00f, 0.18f, 0.00f, 0.0f, 0.0f);
        }
    }

    private static float clamp(float v, float lo, float hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static boolean isFinite(float v) {
        return !Float.isNaN(v) && !Float.isInfinite(v);
    }
}
