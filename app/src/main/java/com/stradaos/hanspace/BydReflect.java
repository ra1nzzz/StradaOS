package com.stradaos.hanspace;

import android.content.Context;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * BYD Auto SDK 反射封装工具。
 *
 * 安全说明：
 * 1. 仅向 getInstance(Context) 传入真实的 context.getApplicationContext()，严禁伪造 FakeContext 或绕过任何权限校验。
 * 2. 自动尝试 bydservice.android.hardware.bydauto.* 与 android.hardware.bydauto.* 两种包前缀。
 * 3. 所有 SecurityException / InvocationTargetException / 反射异常均被安全捕获并按设备记录状态。
 */
public final class BydReflect {

    public static final String PREFIX_PRIMARY = "bydservice.android.hardware.bydauto.";
    public static final String PREFIX_FALLBACK = "android.hardware.bydauto.";

    /** BYD 常见整型无效哨兵值 */
    public static final int SENTINEL_U16 = 0x0000FFFF;       // 65535
    public static final int SENTINEL_U20 = 0x000FFFFF;       // 1048575
    public static final int SENTINEL_NEG_10013 = -10013;     // 0xFFFFD8E3
    public static final int SENTINEL_NEG_10011 = -10011;     // 0xFFFFD8E5

    /** 单个设备的最近一次调用状态 */
    public static final class DeviceStatus {
        public final String className;
        public final String resolvedClassName;
        public final boolean available;
        public final boolean permissionDenied;
        public final String lastError;
        public final long updatedAtMs;

        DeviceStatus(String className, String resolvedClassName, boolean available,
                     boolean permissionDenied, String lastError, long updatedAtMs) {
            this.className = className;
            this.resolvedClassName = resolvedClassName;
            this.available = available;
            this.permissionDenied = permissionDenied;
            this.lastError = lastError;
            this.updatedAtMs = updatedAtMs;
        }
    }

    /** 监听器动态代理收到的标准化事件数据 */
    public static final class EventData {
        public final Integer deviceType;
        public final Integer eventType;
        public final Integer intValue;
        public final Double doubleValue;
        public final byte[] bufferData;
        public final Object rawData;
        public final String callbackName;

        public EventData(Integer deviceType, Integer eventType, Integer intValue,
                         Double doubleValue, byte[] bufferData, Object rawData, String callbackName) {
            this.deviceType = deviceType;
            this.eventType = eventType;
            this.intValue = intValue;
            this.doubleValue = doubleValue;
            this.bufferData = bufferData;
            this.rawData = rawData;
            this.callbackName = callbackName;
        }
    }

    public interface EventCallback {
        void onDataChanged(EventData event);
        void onError(int errorCode, String message);
    }

    private static final Object MISSING_CLASS = new Object();
    private static final long DEVICE_FAIL_BACKOFF_MS = 30_000L;
    private static final ConcurrentHashMap<String, Object> CLASS_CACHE = new ConcurrentHashMap<String, Object>();
    private static final ConcurrentHashMap<String, Object> DEVICE_CACHE = new ConcurrentHashMap<String, Object>();
    private static final ConcurrentHashMap<String, Long> DEVICE_FAIL_AT = new ConcurrentHashMap<String, Long>();
    private static final ConcurrentHashMap<String, Method> METHOD_CACHE = new ConcurrentHashMap<String, Method>();
    private static final ConcurrentHashMap<String, Boolean> MISSING_METHODS = new ConcurrentHashMap<String, Boolean>();
    private static final ConcurrentHashMap<String, DeviceStatus> STATUS_MAP = new ConcurrentHashMap<String, DeviceStatus>();

    private BydReflect() { }

    // ───────────────────────── 哨兵值解码（JVM 可直接单测） ─────────────────────────

    /**
     * 解码 BYD SDK 返回的整型值；命中无效哨兵时返回 null。
     */
    public static Integer decodeInt(int raw) {
        if (raw == SENTINEL_U16 || raw == SENTINEL_U20
            || raw == SENTINEL_NEG_10013 || raw == SENTINEL_NEG_10011) {
            return null;
        }
        return Integer.valueOf(raw);
    }

    /**
     * 解码 BYD SDK 返回的浮点值；NaN、无穷大或 -1.0f 返回 null。
     */
    public static Float decodeFloat(float raw) {
        if (Float.isNaN(raw) || Float.isInfinite(raw) || raw == -1.0f) {
            return null;
        }
        return Float.valueOf(raw);
    }

    /**
     * 将 IEEE 754 原始位模式转为浮点并应用哨兵过滤。
     */
    public static Float decodeFloatBits(int bits) {
        return decodeFloat(Float.intBitsToFloat(bits));
    }

    // ───────────────────────── 类与实例获取 ─────────────────────────

    /**
     * 按前缀回退顺序解析 BYD SDK 类。className 可为相对子路径（如 "ac.BYDAutoAcDevice"）或完整类名。
     */
    public static Class<?> resolveClass(String className) {
        if (className == null || className.length() == 0) return null;
        Object cached = CLASS_CACHE.get(className);
        if (cached != null) return cached == MISSING_CLASS ? null : (Class<?>) cached;

        String[] candidates = candidateClassNames(className);
        for (int i = 0; i < candidates.length; i++) {
            String full = candidates[i];
            try {
                Class<?> cls = Class.forName(full);
                CLASS_CACHE.put(className, cls);
                return cls;
            } catch (Throwable ignored) { }
        }
        CLASS_CACHE.put(className, MISSING_CLASS);
        recordStatus(className, null, false, false, "未找到类: " + className);
        return null;
    }

    public static boolean hasClass(String className) {
        return resolveClass(className) != null;
    }

    /**
     * 通过真实 Application Context 调用 getInstance(Context) 获取 BYD 设备实例。
     * 严禁使用任何伪造 Context 或权限绕过逻辑。
     */
    public static Object getDeviceInstance(Context realCtx, String className) {
        if (realCtx == null || className == null || className.length() == 0) return null;
        Object cached = DEVICE_CACHE.get(className);
        if (cached != null) return cached;
        Long failedAt = DEVICE_FAIL_AT.get(className);
        long now = System.currentTimeMillis();
        if (failedAt != null && (now - failedAt.longValue()) < DEVICE_FAIL_BACKOFF_MS) {
            return null;
        }

        Class<?> cls = resolveClass(className);
        if (cls == null) return null;

        Context appCtx = realCtx.getApplicationContext();
        if (appCtx == null) appCtx = realCtx;

        try {
            Method getInst = cls.getDeclaredMethod("getInstance", Context.class);
            getInst.setAccessible(true);
            Object inst = getInst.invoke(null, appCtx);
            if (inst != null) {
                DEVICE_FAIL_AT.remove(className);
                DEVICE_CACHE.put(className, inst);
                recordStatus(className, cls.getName(), true, false, "");
                return inst;
            }
            DEVICE_FAIL_AT.put(className, Long.valueOf(now));
            recordStatus(className, cls.getName(), false, false, "getInstance 返回 null");
        } catch (Throwable t) {
            DEVICE_FAIL_AT.put(className, Long.valueOf(now));
            handleError(className, cls.getName(), false, t);
        }
        return null;
    }

    // ───────────────────────── 反射调用（带方法缓存） ─────────────────────────

    public static Integer callInt(Object target, String deviceKey, String methodName,
                                  Class<?>[] paramTypes, Object... args) {
        Object res = callObject(target, deviceKey, methodName, paramTypes, args);
        if (res instanceof Integer) return (Integer) res;
        if (res instanceof Number) return Integer.valueOf(((Number) res).intValue());
        return null;
    }

    public static Double callDouble(Object target, String deviceKey, String methodName,
                                    Class<?>[] paramTypes, Object... args) {
        Object res = callObject(target, deviceKey, methodName, paramTypes, args);
        if (res instanceof Number) return Double.valueOf(((Number) res).doubleValue());
        return null;
    }

    public static String callString(Object target, String deviceKey, String methodName,
                                    Class<?>[] paramTypes, Object... args) {
        Object res = callObject(target, deviceKey, methodName, paramTypes, args);
        return res instanceof String ? (String) res : null;
    }

    public static boolean callVoid(Object target, String deviceKey, String methodName,
                                   Class<?>[] paramTypes, Object... args) {
        if (target == null || methodName == null) return false;
        String clsName = target.getClass().getName();
        String key = deviceKey != null ? deviceKey : clsName;
        Method m = findMethod(target.getClass(), methodName, paramTypes);
        if (m == null) {
            // Do not overwrite an earlier real permission/invocation error with "未找到方法"
            DeviceStatus prev = STATUS_MAP.get(key);
            if (prev == null || (!prev.permissionDenied && (prev.lastError == null || prev.lastError.length() == 0))) {
                recordStatus(key, clsName, true, false, "未找到方法: " + methodName);
            }
            return false;
        }
        try {
            m.invoke(target, args);
            recordStatus(key, clsName, true, false, "");
            return true;
        } catch (Throwable t) {
            handleError(key, clsName, true, t);
            return false;
        }
    }

    /** Readable description of BYD AC return codes (L0 pure helper; aliased by BydAutoServiceClient). */
    public static String describeAcReturnCode(int code) {
        if (code == 0 || code == 5) return "成功";
        if (code == -2147482648) return "车机拒绝指令 (AC_COMMAND_FAILED)";
        if (code == -2147482647) return "CAN 总线忙 (AC_COMMAND_BUSY)";
        if (code == -2147482646) return "指令超时 (AC_COMMAND_TIMEOUT)";
        if (code == -2147482645) return "参数无效 (AC_COMMAND_INVALID_VALUE)";
        return "返回码 " + code;
    }

    /**
     * Calls a BYD SDK setter method that returns an int status code (0 or 5 = accepted;
     * negative values = AC_COMMAND_FAILED/BUSY/TIMEOUT/INVALID_VALUE).
     * Void-returning methods are treated as accepted when no exception is thrown.
     */
    public static boolean callCommand(Object target, String deviceKey, String methodName,
                                      Class<?>[] paramTypes, Object... args) {
        if (target == null || methodName == null) return false;
        String clsName = target.getClass().getName();
        String key = deviceKey != null ? deviceKey : clsName;
        Method m = findMethod(target.getClass(), methodName, paramTypes);
        if (m == null) {
            DeviceStatus prev = STATUS_MAP.get(key);
            if (prev == null || (!prev.permissionDenied && (prev.lastError == null || prev.lastError.length() == 0))) {
                recordStatus(key, clsName, true, false, "未找到方法: " + methodName);
            }
            return false;
        }
        try {
            Object val = m.invoke(target, args);
            if (val instanceof Number) {
                int code = ((Number) val).intValue();
                if (code == 0 || code == 5) {
                    recordStatus(key, clsName, true, false, "");
                    return true;
                }
                if (code == 1 && !"ac.BYDAutoAcDevice".equals(key)) {
                    recordStatus(key, clsName, true, false, "");
                    return true;
                }
                String desc = "ac.BYDAutoAcDevice".equals(key)
                    ? describeAcReturnCode(code)
                    : ("返回码 " + code);
                recordStatus(key, clsName, true, false, methodName + " 执行失败：" + desc);
                return false;
            }
            if (val instanceof Boolean) {
                boolean ok = ((Boolean) val).booleanValue();
                recordStatus(key, clsName, true, false, ok ? "" : (methodName + " 返回 false"));
                return ok;
            }
            recordStatus(key, clsName, true, false, "");
            return true;
        } catch (Throwable t) {
            handleError(key, clsName, true, t);
            return false;
        }
    }

    public static Object callObject(Object target, String deviceKey, String methodName,
                                    Class<?>[] paramTypes, Object... args) {
        if (target == null || methodName == null) return null;
        String clsName = target.getClass().getName();
        Method m = findMethod(target.getClass(), methodName, paramTypes);
        if (m == null) {
            return null;
        }
        try {
            Object val = m.invoke(target, args);
            recordStatus(deviceKey != null ? deviceKey : clsName, clsName, true, false, "");
            return val;
        } catch (Throwable t) {
            handleError(deviceKey != null ? deviceKey : clsName, clsName, true, t);
            return null;
        }
    }

    /**
     * 通过动态代理注册 BYD 监听器接口。
     * 注意：BYD 内部 ConcurrentHashMap 会调用 hashCode/equals，必须在此正确处理 Object 方法。
     *
     * @return 成功创建的 Proxy 实例（供 unregisterListener 使用），失败返回 null
     */
    public static Object registerListener(Object device, String deviceKey,
                                          String listenerInterfaceName, final EventCallback callback) {
        if (device == null || callback == null || listenerInterfaceName == null) return null;
        Class<?> iface = resolveClass(listenerInterfaceName);
        if (iface == null || !iface.isInterface()) {
            // 部分固件是抽象类 AbsBYDAuto*Listener，动态代理仅支持接口，此时安全跳过
            recordStatus(deviceKey, device.getClass().getName(), true, false,
                "监听器非接口类型，跳过代理注册: " + listenerInterfaceName);
            return null;
        }
        try {
            Object proxy = Proxy.newProxyInstance(
                iface.getClassLoader(),
                new Class<?>[]{iface},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object p, Method method, Object[] args) {
                        String name = method.getName();
                        if ("hashCode".equals(name)) return Integer.valueOf(System.identityHashCode(p));
                        if ("equals".equals(name)) return Boolean.valueOf(args != null && args.length == 1 && p == args[0]);
                        if ("toString".equals(name)) return "BydReflectListener(" + deviceKey + ")";
                        try {
                            if ("onError".equals(name)) {
                                int code = 0;
                                String msg = "";
                                if (args != null) {
                                    if (args.length > 0 && args[0] instanceof Number) {
                                        code = ((Number) args[0]).intValue();
                                    }
                                    if (args.length > 1 && args[1] != null) {
                                        msg = String.valueOf(args[1]);
                                    }
                                }
                                callback.onError(code, msg);
                            } else if ("onDataChanged".equals(name) || "onDataEventChanged".equals(name)) {
                                callback.onDataChanged(extractEventData(name, args));
                            }
                        } catch (Throwable ignored) { }
                        return defaultValue(method.getReturnType());
                    }
                }
            );
            boolean ok = callVoid(device, deviceKey, "registerListener", new Class<?>[]{iface}, proxy);
            return ok ? proxy : null;
        } catch (Throwable t) {
            handleError(deviceKey, device.getClass().getName(), true, t);
            return null;
        }
    }

    public static void unregisterListener(Object device, String deviceKey,
                                          String listenerInterfaceName, Object proxy) {
        if (device == null || proxy == null || listenerInterfaceName == null) return;
        Class<?> iface = resolveClass(listenerInterfaceName);
        if (iface == null || !iface.isInterface()) return;
        callVoid(device, deviceKey, "unregisterListener", new Class<?>[]{iface}, proxy);
    }

    // ───────────────────────── 状态查询 ─────────────────────────

    public static DeviceStatus getStatus(String className) {
        return className == null ? null : STATUS_MAP.get(className);
    }

    public static String lastError(String className) {
        DeviceStatus s = getStatus(className);
        return s != null ? s.lastError : "";
    }

    public static boolean isPermissionDenied(String className) {
        DeviceStatus s = getStatus(className);
        return s != null && s.permissionDenied;
    }

    public static Map<String, DeviceStatus> snapshotStatuses() {
        return new ConcurrentHashMap<String, DeviceStatus>(STATUS_MAP);
    }

    public static void clearCaches() {
        CLASS_CACHE.clear();
        DEVICE_CACHE.clear();
        METHOD_CACHE.clear();
        MISSING_METHODS.clear();
        STATUS_MAP.clear();
    }

    // ───────────────────────── 内部辅助 ─────────────────────────

    private static String[] candidateClassNames(String className) {
        if (className.startsWith(PREFIX_PRIMARY) || className.startsWith(PREFIX_FALLBACK)) {
            String suffix = className.startsWith(PREFIX_PRIMARY)
                ? className.substring(PREFIX_PRIMARY.length())
                : className.substring(PREFIX_FALLBACK.length());
            return new String[]{PREFIX_PRIMARY + suffix, PREFIX_FALLBACK + suffix};
        }
        if (className.indexOf('.') >= 0 && (className.startsWith("com.") || className.startsWith("java."))) {
            return new String[]{className};
        }
        return new String[]{PREFIX_PRIMARY + className, PREFIX_FALLBACK + className, className};
    }

    private static Method findMethod(Class<?> cls, String name, Class<?>[] paramTypes) {
        Class<?>[] safeParams = paramTypes != null ? paramTypes : new Class<?>[0];
        String key = cls.getName() + "#" + name + Arrays.toString(safeParams);
        if (MISSING_METHODS.containsKey(key)) return null;
        Method cached = METHOD_CACHE.get(key);
        if (cached != null) return cached;
        try {
            Method m = cls.getMethod(name, safeParams);
            m.setAccessible(true);
            METHOD_CACHE.put(key, m);
            return m;
        } catch (Throwable ignored) { }
        try {
            Method m = cls.getDeclaredMethod(name, safeParams);
            m.setAccessible(true);
            METHOD_CACHE.put(key, m);
            return m;
        } catch (Throwable ignored) { }
        MISSING_METHODS.put(key, Boolean.TRUE);
        return null;
    }

    private static EventData extractEventData(String callbackName, Object[] args) {
        Integer dev = null;
        Integer evt = null;
        Integer intVal = null;
        Double dblVal = null;
        byte[] buf = null;
        Object raw = null;
        if (args != null && args.length > 0) {
            if (args.length >= 2 && args[0] instanceof Number) {
                evt = Integer.valueOf(((Number) args[0]).intValue());
                raw = args[1];
            } else {
                raw = args[0];
            }
            if (raw != null) {
                dev = reflectIntMember(raw, "getDeviceType", "deviceType");
                if (evt == null) evt = reflectIntMember(raw, "getEventType", "eventType");
                intVal = reflectIntMember(raw, "getValue", "intValue");
                if (intVal == null) intVal = reflectIntMember(raw, "getIntValue", "mIntValue");
                dblVal = reflectDoubleMember(raw, "getDoubleValue", "doubleValue");
                Object b = reflectObjectMember(raw, "getBufferData", "bufferData");
                if (b instanceof byte[]) buf = (byte[]) b;
                Object d = reflectObjectMember(raw, "getData", "data");
                if (d != null) {
                    if (intVal == null && d instanceof Number) intVal = Integer.valueOf(((Number) d).intValue());
                    raw = d;
                }
            }
        }
        return new EventData(dev, evt, intVal, dblVal, buf, raw, callbackName);
    }

    private static Integer reflectIntMember(Object obj, String getter, String fieldName) {
        try {
            Method m = obj.getClass().getMethod(getter);
            Object v = m.invoke(obj);
            if (v instanceof Number) return Integer.valueOf(((Number) v).intValue());
        } catch (Throwable ignored) { }
        try {
            Field f = obj.getClass().getField(fieldName);
            Object v = f.get(obj);
            if (v instanceof Number) return Integer.valueOf(((Number) v).intValue());
        } catch (Throwable ignored) { }
        return null;
    }

    private static Double reflectDoubleMember(Object obj, String getter, String fieldName) {
        try {
            Method m = obj.getClass().getMethod(getter);
            Object v = m.invoke(obj);
            if (v instanceof Number) return Double.valueOf(((Number) v).doubleValue());
        } catch (Throwable ignored) { }
        try {
            Field f = obj.getClass().getField(fieldName);
            Object v = f.get(obj);
            if (v instanceof Number) return Double.valueOf(((Number) v).doubleValue());
        } catch (Throwable ignored) { }
        return null;
    }

    private static Object reflectObjectMember(Object obj, String getter, String fieldName) {
        try {
            Method m = obj.getClass().getMethod(getter);
            return m.invoke(obj);
        } catch (Throwable ignored) { }
        try {
            Field f = obj.getClass().getField(fieldName);
            return f.get(obj);
        } catch (Throwable ignored) { }
        return null;
    }

    private static void handleError(String deviceKey, String resolvedClass, boolean available, Throwable t) {
        Throwable cause = t;
        if (t instanceof InvocationTargetException && ((InvocationTargetException) t).getTargetException() != null) {
            cause = ((InvocationTargetException) t).getTargetException();
        }
        boolean denied = isSecurityThrowable(cause);
        String msg = denied
            ? "缺少权限 (" + cause.getClass().getSimpleName() + "): " + safeMsg(cause)
            : cause.getClass().getSimpleName() + ": " + safeMsg(cause);
        recordStatus(deviceKey, resolvedClass, available, denied, msg);
    }

    static boolean isSecurityThrowable(Throwable t) {
        if (t == null) return false;
        if (t instanceof SecurityException) return true;
        String msg = t.getMessage();
        if (msg == null) return false;
        return msg.contains("BYDAUTO_") || msg.contains("Permission Denial") || msg.contains("requires android.permission");
    }

    private static String safeMsg(Throwable t) {
        String m = t != null ? t.getMessage() : null;
        return m != null ? m : "";
    }

    private static void recordStatus(String key, String resolved, boolean available,
                                     boolean permissionDenied, String error) {
        if (key == null) return;
        STATUS_MAP.put(key, new DeviceStatus(
            key, resolved != null ? resolved : "", available, permissionDenied,
            error != null ? error : "", System.currentTimeMillis()
        ));
    }

    private static Object defaultValue(Class<?> ret) {
        if (ret == null || ret == void.class) return null;
        if (ret == boolean.class) return Boolean.FALSE;
        if (ret == byte.class) return Byte.valueOf((byte) 0);
        if (ret == short.class) return Short.valueOf((short) 0);
        if (ret == char.class) return Character.valueOf('\0');
        if (ret == int.class) return Integer.valueOf(0);
        if (ret == long.class) return Long.valueOf(0L);
        if (ret == float.class) return Float.valueOf(0f);
        if (ret == double.class) return Double.valueOf(0d);
        return null;
    }
}
