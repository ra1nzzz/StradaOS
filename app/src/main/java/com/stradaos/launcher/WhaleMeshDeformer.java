package com.stradaos.launcher;

/**
 * 零分配 8×10 立绘网格形变器（99 顶点 / 198 float，直接服务 Canvas.drawBitmapMesh）。
 * 零 android.* 依赖；保证底部行锚定贴合波形基线，且全部输出有限可控。
 */
public final class WhaleMeshDeformer {

    public static final int MESH_COLS = 8;
    public static final int MESH_ROWS = 10;
    public static final int VERT_COUNT = (MESH_COLS + 1) * (MESH_ROWS + 1); // 99
    public static final int FLOAT_COUNT = VERT_COUNT * 2;                    // 198

    private WhaleMeshDeformer() { }

    public static void buildDeformedVerts(float[] outVerts,
                                          float left, float top,
                                          float width, float height,
                                          WhaleAvatarEngine.FrameState f,
                                          float tapBounce) {
        if (outVerts == null || outVerts.length < FLOAT_COUNT) return;
        float w = finiteOr(width, 1f);
        float h = finiteOr(height, 1f);
        float l = finiteOr(left, 0f);
        float t = finiteOr(top, 0f);

        float headYaw = f != null ? clamp(finiteOr(f.headYaw, 0f), -2.5f, 2.5f) : 0f;
        float headPitch = f != null ? clamp(finiteOr(f.headPitch, 0f), -2.5f, 2.5f) : 0f;
        float headRoll = f != null ? clamp(finiteOr(f.headRoll, 0f), -2.5f, 2.5f) : 0f;
        float breathDelta = f != null ? clamp(finiteOr(f.breathScale, 1f) - 1f, -0.04f, 0.05f) : 0f;
        float inhaleLift = f != null ? clamp(finiteOr(f.inhaleLift, 0f), 0f, 1f) : 0f;
        float ahogeAngle = f != null ? clamp(finiteOr(f.ahogeAngle, 0f), -1.5f, 1.5f) : 0f;
        float hairSway = f != null ? clamp(finiteOr(f.hairSway, 0f), -1.5f, 1.5f) : 0f;
        float hairTipSway = f != null ? clamp(finiteOr(f.hairTipSway, 0f), -1.8f, 1.8f) : 0f;
        float bounce = clamp(finiteOr(tapBounce, 0f), -1.0f, 1.0f);

        float maxDx = Math.abs(w) * 0.06f;
        float maxDy = Math.abs(h) * 0.06f;

        float pivotX = l + 0.50f * w;
        float pivotY = t + 0.44f * h;

        int idx = 0;
        for (int row = 0; row <= MESH_ROWS; row++) {
            float v = row / (float) MESH_ROWS;
            boolean isBottom = (row == MESH_ROWS);
            float by = t + v * h;
            float bottomPin = isBottom ? 0.0f : (1.0f - smoothstep(0.84f, 1.0f, v));

            // 头部区域权重 (0..0.48)
            float headMask = (1.0f - smoothstep(0.32f, 0.54f, v)) * bottomPin;
            // 胸肩区域呼吸与吸气权重 (0.45..0.80)
            float torsoDist = (v - 0.62f) / 0.19f;
            float torsoMask = (float) Math.exp(-(torsoDist * torsoDist)) * bottomPin;
            // 顶部呆毛轻微摆动权重
            float ahogeV = 1.0f - smoothstep(0.0f, 0.22f, v);

            for (int col = 0; col <= MESH_COLS; col++) {
                float u = col / (float) MESH_COLS;
                float bx = l + u * w;

                if (isBottom) {
                    outVerts[idx++] = bx;
                    outVerts[idx++] = by;
                    continue;
                }

                float dx = 0f;
                float dy = 0f;

                // 1) 头部微转、点头与轻歪
                if (headMask > 0.001f) {
                    dx += headYaw * w * 0.011f * headMask;
                    dy += headPitch * h * 0.008f * headMask;

                    float angle = headRoll * 0.022f * headMask;
                    float rx = bx - pivotX;
                    float ry = by - pivotY;
                    float cos = (float) Math.cos(angle);
                    float sin = (float) Math.sin(angle);
                    dx += (rx * cos - ry * sin) - rx;
                    dy += (rx * sin + ry * cos) - ry;
                }

                // 2) 顶部呆毛随动
                if (ahogeV > 0.001f) {
                    float du = (u - 0.50f) / 0.28f;
                    float ahogeMask = ahogeV * (float) Math.exp(-(du * du));
                    dx += ahogeAngle * w * 0.018f * ahogeMask;
                }

                // 3) 胸肩呼吸缩放 + 发声前吸气上提
                if (torsoMask > 0.001f) {
                    float expand = breathDelta * 0.72f + inhaleLift * 0.012f;
                    dx += (u - 0.50f) * w * expand * torsoMask;
                    dy -= (breathDelta * h * 0.45f + inhaleLift * h * 0.014f) * torsoMask;
                }

                // 4) 外侧长发根→梢两级滞后摇曳 (u <= 0.28 或 u >= 0.72, v in 0.22..0.95)
                if ((u <= 0.28f || u >= 0.72f) && v >= 0.22f && v <= 0.96f) {
                    float edgeW = u <= 0.28f ? ((0.28f - u) / 0.28f) : ((u - 0.72f) / 0.28f);
                    float hv = clamp((v - 0.22f) / 0.73f, 0f, 1f);
                    float swayVal = hairSway * (1.0f - hv) + hairTipSway * hv;
                    dx += swayVal * w * 0.024f * edgeW * hv * bottomPin;
                }

                // 5) 点击轻弹挤压拉伸
                if (Math.abs(bounce) > 0.001f) {
                    float upper = 1.0f - v;
                    dx += (u - 0.50f) * w * (-bounce * 0.025f) * upper * bottomPin;
                    dy += bounce * h * 0.022f * upper * bottomPin;
                }

                dx = clamp(finiteOr(dx, 0f), -maxDx, maxDx);
                dy = clamp(finiteOr(dy, 0f), -maxDy, maxDy);
                outVerts[idx++] = finiteOr(bx + dx, bx);
                outVerts[idx++] = finiteOr(by + dy, by);
            }
        }
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        if (edge1 <= edge0) return x >= edge1 ? 1f : 0f;
        float t = clamp((x - edge0) / (edge1 - edge0), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private static float clamp(float v, float lo, float hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }

    private static float finiteOr(float v, float fallback) {
        return (!Float.isNaN(v) && !Float.isInfinite(v)) ? v : fallback;
    }
}
