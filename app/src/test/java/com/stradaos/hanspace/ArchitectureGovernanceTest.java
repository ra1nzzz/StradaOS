package com.stradaos.hanspace;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Stack;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Machine-enforceable architecture governance guardrails for HanSpace (StradaOS BYD Han Edition).
 *
 * Prevents regression of:
 * 1. Acyclic layered DAG across all Han/Byd/DshGo/Cockpit/Whale/China classes (Tarjan SCC == 0)
 * 2. L0/L1 foundation purity (HanPrefs, HanDesignTokens, BydReflect, BydHanDmiProfile, DshGoProviders)
 * 3. Single Source of Truth for SharedPreferences file ("launcher") and canonical Mirage.boxBlur
 * 4. Unified HanModalSheet UI (zero legacy AlertDialog in HanSpace/BYD/DSHGO subsystems)
 * 5. BydHal -> SnapshotObserver decoupling & DshGoRuntime locator decoupling (static + runtime)
 * 6. BYD DiLink anti-block manifest & Chinese resource invariants
 * 7. Project knowledge base integrity (unique frontmatter IDs, zero broken/escaping/absolute links)
 */
public class ArchitectureGovernanceTest {

    private static final String[] SUBSYSTEM_PREFIXES = {
        "Han", "Byd", "DshGo", "CockpitLayout", "Whale", "China"
    };

    private static final Pattern PREF_FILE_LITERAL =
        Pattern.compile("\\bPREF_FILE\\s*=\\s*\"launcher\"");
    private static final Pattern BOX_BLUR_DEF =
        Pattern.compile("\\b(?:public|private|protected|static)\\s+[\\w<>\\[\\],\\s]*\\bboxBlur\\s*\\(");
    private static final Pattern MD_LINK =
        Pattern.compile("(?<!!)\\[[^\\]]+\\]\\(([^)]+)\\)");
    private static final Pattern FM_ID =
        Pattern.compile("^id\\s*:\\s*['\"]?([^'\"\\s]+)", Pattern.MULTILINE);
    private static final Pattern ABS_LOCAL_PATH =
        Pattern.compile("^(?:[A-Za-z]:[\\\\/]|/|\\\\\\\\)");

    private static File resolveRepoRoot() {
        File cur;
        try {
            cur = new File(".").getCanonicalFile();
        } catch (IOException e) {
            cur = new File(".").getAbsoluteFile();
        }
        File probe = cur;
        for (int i = 0; i < 4 && probe != null; i++) {
            if (new File(probe, "app/src/main/java/com/stradaos/hanspace").isDirectory()) {
                return probe;
            }
            probe = probe.getParentFile();
        }
        fail("Unable to locate repository root from cwd=" + cur.getAbsolutePath());
        return cur;
    }

    private static File resolveJavaSrcDir() {
        return new File(resolveRepoRoot(), "app/src/main/java/com/stradaos/hanspace");
    }

    private static boolean isSubsystemClass(String name) {
        for (int i = 0; i < SUBSYSTEM_PREFIXES.length; i++) {
            if (name.startsWith(SUBSYSTEM_PREFIXES[i])) return true;
        }
        return false;
    }

    private static Map<String, File> listJavaClasses(boolean subsystemOnly) {
        File dir = resolveJavaSrcDir();
        File[] files = dir.listFiles();
        assertTrue("Java source directory must exist: " + dir.getPath(), dir.isDirectory() && files != null);
        Map<String, File> result = new TreeMap<String, File>();
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            String n = f.getName();
            if (!f.isFile() || !n.endsWith(".java")) continue;
            String cls = n.substring(0, n.length() - 5);
            if (!subsystemOnly || isSubsystemClass(cls)) {
                result.put(cls, f);
            }
        }
        return result;
    }

    private static String readUtf8(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
            String s = new String(out.toByteArray(), "UTF-8");
            if (s.length() > 0 && s.charAt(0) == '\uFEFF') s = s.substring(1);
            return s;
        } finally {
            in.close();
        }
    }

    /** Strips line comments, block comments, string literals, and char literals for clean AST-free symbol scanning. */
    private static String stripCommentsAndStrings(String src) {
        StringBuilder sb = new StringBuilder(src.length());
        int n = src.length();
        int i = 0;
        while (i < n) {
            char c = src.charAt(i);
            char next = (i + 1 < n) ? src.charAt(i + 1) : '\0';
            if (c == '/' && next == '/') {
                i += 2;
                while (i < n && src.charAt(i) != '\n') i++;
                sb.append('\n');
            } else if (c == '/' && next == '*') {
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) {
                    if (src.charAt(i) == '\n') sb.append('\n');
                    i++;
                }
                i += 2;
                sb.append(' ');
            } else if (c == '"') {
                sb.append("\"\"");
                i++;
                while (i < n) {
                    char sc = src.charAt(i);
                    if (sc == '\\' && i + 1 < n) {
                        i += 2;
                    } else if (sc == '"') {
                        i++;
                        break;
                    } else {
                        i++;
                    }
                }
            } else if (c == '\'') {
                sb.append("''");
                i++;
                while (i < n) {
                    char sc = src.charAt(i);
                    if (sc == '\\' && i + 1 < n) {
                        i += 2;
                    } else if (sc == '\'') {
                        i++;
                        break;
                    } else {
                        i++;
                    }
                }
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static Set<String> extractIdentifiers(String strippedCode) {
        Set<String> ids = new HashSet<String>();
        int n = strippedCode.length();
        int start = -1;
        for (int i = 0; i < n; i++) {
            char c = strippedCode.charAt(i);
            if (start < 0) {
                if (Character.isJavaIdentifierStart(c)) start = i;
            } else {
                if (!Character.isJavaIdentifierPart(c)) {
                    ids.add(strippedCode.substring(start, i));
                    start = -1;
                }
            }
        }
        if (start >= 0) ids.add(strippedCode.substring(start));
        return ids;
    }

    private static Map<String, Set<String>> buildSubsystemGraph() throws IOException {
        Map<String, File> classes = listJavaClasses(true);
        Set<String> names = classes.keySet();
        Map<String, Set<String>> adj = new TreeMap<String, Set<String>>();
        for (Map.Entry<String, File> e : classes.entrySet()) {
            String cls = e.getKey();
            String code = stripCommentsAndStrings(readUtf8(e.getValue()));
            Set<String> ids = extractIdentifiers(code);
            Set<String> deps = new TreeSet<String>();
            for (String id : ids) {
                if (!id.equals(cls) && names.contains(id)) {
                    deps.add(id);
                }
            }
            adj.put(cls, deps);
        }
        return adj;
    }

    private static final class TarjanScc {
        private final Map<String, Set<String>> graph;
        private final Map<String, Integer> indexMap = new HashMap<String, Integer>();
        private final Map<String, Integer> lowlink = new HashMap<String, Integer>();
        private final Stack<String> stack = new Stack<String>();
        private final Set<String> onStack = new HashSet<String>();
        private final List<List<String>> cycles = new ArrayList<List<String>>();
        private int nextIndex = 0;

        TarjanScc(Map<String, Set<String>> graph) {
            this.graph = graph;
        }

        List<List<String>> findCycles() {
            for (String v : graph.keySet()) {
                if (!indexMap.containsKey(v)) {
                    strongConnect(v);
                }
            }
            return cycles;
        }

        private void strongConnect(String v) {
            indexMap.put(v, nextIndex);
            lowlink.put(v, nextIndex);
            nextIndex++;
            stack.push(v);
            onStack.add(v);

            Set<String> neighbors = graph.get(v);
            if (neighbors != null) {
                for (String w : neighbors) {
                    if (!indexMap.containsKey(w)) {
                        strongConnect(w);
                        lowlink.put(v, Math.min(lowlink.get(v), lowlink.get(w)));
                    } else if (onStack.contains(w)) {
                        lowlink.put(v, Math.min(lowlink.get(v), indexMap.get(w)));
                    }
                }
            }

            if (lowlink.get(v).equals(indexMap.get(v))) {
                List<String> comp = new ArrayList<String>();
                while (true) {
                    String w = stack.pop();
                    onStack.remove(w);
                    comp.add(w);
                    if (w.equals(v)) break;
                }
                if (comp.size() > 1) {
                    Collections.sort(comp);
                    cycles.add(comp);
                }
            }
        }
    }

    // ───────────────────────── 1. Acyclic Layered DAG ─────────────────────────

    @Test
    public void testHanSpaceSubsystemStrictAcyclicDag() throws Exception {
        Map<String, Set<String>> graph = buildSubsystemGraph();
        assertTrue("Expected at least 60 HanSpace/BYD/DSHGO classes, got " + graph.size(), graph.size() >= 60);

        List<List<String>> cycles = new TarjanScc(graph).findCycles();
        assertTrue("Circular dependency SCC detected in HanSpace subsystem: " + cycles, cycles.isEmpty());
    }

    // ───────────────────────── 2. L0/L1 Foundation Purity ─────────────────────────

    @Test
    public void testFoundationLayerZeroUpwardDependencies() throws Exception {
        Map<String, Set<String>> graph = buildSubsystemGraph();

        assertEquals("L0 HanPrefs must have zero subsystem dependencies",
            Collections.<String>emptySet(), graph.get("HanPrefs"));
        assertEquals("L0 HanDesignTokens must have zero subsystem dependencies",
            Collections.<String>emptySet(), graph.get("HanDesignTokens"));
        assertEquals("L0 BydReflect must have zero subsystem dependencies",
            Collections.<String>emptySet(), graph.get("BydReflect"));

        assertEquals("L1 BydHanDmiProfile may only depend on HanPrefs",
            new TreeSet<String>(Collections.singletonList("HanPrefs")),
            graph.get("BydHanDmiProfile"));

        assertEquals("L1 DshGoProviders may only depend on HanPrefs & DshGoWakeWordMatcher",
            new TreeSet<String>(Arrays.asList("DshGoWakeWordMatcher", "HanPrefs")),
            graph.get("DshGoProviders"));

        assertEquals("L1 HanMotion may only depend on HanPrefs",
            new TreeSet<String>(Collections.singletonList("HanPrefs")),
            graph.get("HanMotion"));

        assertEquals("L1 HanLiquidGlass may only depend on HanDesignTokens & HanPrefs",
            new TreeSet<String>(Arrays.asList("HanDesignTokens", "HanPrefs")),
            graph.get("HanLiquidGlass"));

        assertEquals("L2 HanUiControls may only depend on HanDesignTokens, HanDockIcons, HanLiquidGlass & HanMotion",
            new TreeSet<String>(Arrays.asList("HanDesignTokens", "HanDockIcons", "HanLiquidGlass", "HanMotion")),
            graph.get("HanUiControls"));

        assertEquals("L1 DshGoBalanceClient may only depend on DshGoProviders & HanPrefs",
            new TreeSet<String>(Arrays.asList("DshGoProviders", "HanPrefs")),
            graph.get("DshGoBalanceClient"));

        assertEquals("L1 DshGoLocalMemoryStore may only depend on DshGoProviders & HanPrefs",
            new TreeSet<String>(Arrays.asList("DshGoProviders", "HanPrefs")),
            graph.get("DshGoLocalMemoryStore"));

        assertEquals("L2 DshGoMemoryClient may only depend on DshGoLocalMemoryStore, DshGoProviders & HanPrefs",
            new TreeSet<String>(Arrays.asList("DshGoLocalMemoryStore", "DshGoProviders", "HanPrefs")),
            graph.get("DshGoMemoryClient"));

        assertEquals("L2 DshGoProactiveHub may only depend on BydHal, BydSentryTelemetry, DshGoBalanceClient, DshGoMemoryClient, DshGoProviders & HanPrefs",
            new TreeSet<String>(Arrays.asList("BydHal", "BydSentryTelemetry", "DshGoBalanceClient", "DshGoMemoryClient", "DshGoProviders", "HanPrefs")),
            graph.get("DshGoProactiveHub"));
    }

    @Test
    public void testUnifiedMotionAdoptionAcrossCoreUi() throws Exception {
        Map<String, Set<String>> graph = buildSubsystemGraph();
        String[] motionConsumers = {
            "HanModalSheet", "BydCockpitPanel", "DshGoPanel", "BydSetupWizardDialog",
            "HanSpaceView", "HanMapCard", "CockpitLayoutEngine", "HanMusicLyricsView",
            "HanCarModelView", "HanSystemSheets", "HanCardStudioSheet", "HanAiPilotCard"
        };
        for (int i = 0; i < motionConsumers.length; i++) {
            String cls = motionConsumers[i];
            Set<String> deps = graph.get(cls);
            assertTrue("Core UI class must adopt unified HanMotion engine: " + cls,
                deps != null && deps.contains("HanMotion"));
        }
    }

    // ───────────────────────── 3. Single Source of Truth: PREF_FILE ─────────────────────────

    @Test
    public void testSingleSourceOfTruthForPrefFile() throws Exception {
        Map<String, File> all = listJavaClasses(false);
        List<String> owners = new ArrayList<String>();
        for (Map.Entry<String, File> e : all.entrySet()) {
            String raw = readUtf8(e.getValue());
            if (PREF_FILE_LITERAL.matcher(raw).find()) {
                owners.add(e.getKey());
            }
        }
        assertEquals("Only HanPrefs may declare PREF_FILE = \"launcher\"",
            Collections.singletonList("HanPrefs"), owners);
    }

    // ───────────────────────── 4. Canonical boxBlur Implementation ─────────────────────────

    @Test
    public void testCanonicalBoxBlurImplementation() throws Exception {
        Map<String, File> all = listJavaClasses(false);
        List<String> definers = new ArrayList<String>();
        for (Map.Entry<String, File> e : all.entrySet()) {
            String stripped = stripCommentsAndStrings(readUtf8(e.getValue()));
            if (BOX_BLUR_DEF.matcher(stripped).find()) {
                definers.add(e.getKey());
            }
        }
        assertEquals("Only Mirage may define boxBlur(...)",
            Collections.singletonList("Mirage"), definers);
    }

    // ───────────────────────── 5. Zero Legacy AlertDialogs Across Entire App ─────────────────────────

    @Test
    public void testZeroLegacyAlertDialogsInHanSpaceSubsystem() throws Exception {
        Map<String, File> all = listJavaClasses(false);
        List<String> offenders = new ArrayList<String>();
        for (Map.Entry<String, File> e : all.entrySet()) {
            String stripped = stripCommentsAndStrings(readUtf8(e.getValue()));
            if (extractIdentifiers(stripped).contains("AlertDialog")) {
                offenders.add(e.getKey());
            }
        }
        assertTrue("Legacy AlertDialog usage found in codebase (use HanModalSheet): " + offenders,
            offenders.isEmpty());
    }

    // ───────────────────────── 5b. DEC-01/DEC-02 Pure HanSpace Specialization Guard ─────────────────────────

    @Test
    public void testPureHanSpaceSpecializationNoUpstreamLegacy() throws Exception {
        File repo = resolveRepoRoot();
        File javaDir = resolveJavaSrcDir();

        assertTrue("DEC-01: HanSpaceActivity.java must exist", new File(javaDir, "HanSpaceActivity.java").isFile());

        String[] bannedClasses = {
            "Main.java", "Prem.java", "Trial.java", "Lic.java",
            "Obd.java", "ObdDialogs.java", "Elm.java", "DtcInfo.java", "UsbSerial.java",
            "Fyt.java", "FytBt.java", "FytMusicService.java",
            "PinActivity.java", "FakeHome.java", "Aurora.java", "Cockpit.java",
            "Cobalto.java", "Faro.java", "Carbono.java", "Cards.java", "Arco.java",
            "ApkProvider.java", "LinkServer.java", "VehiclePanel.java", "PhonePanel.java"
        };
        for (int i = 0; i < bannedClasses.length; i++) {
            assertFalse("DEC-01/DEC-02: Removed legacy class reappeared: " + bannedClasses[i],
                new File(javaDir, bannedClasses[i]).exists());
        }

        String[] bannedDirs = {
            "app/src/play", "app/src/home", "app/src/github",
            "app/src/hiddenapi", "app/src/legacy",
            "app/src/main/assets/ic", "app/src/main/assets/obd", "app/src/main/assets/guide",
            "fastlane", "worker", "link"
        };
        for (int i = 0; i < bannedDirs.length; i++) {
            assertFalse("DEC-02: Stripped upstream directory reappeared: " + bannedDirs[i],
                new File(repo, bannedDirs[i]).exists());
        }

        String gradle = readUtf8(new File(repo, "app/build.gradle"));
        assertFalse("DEC-02: app/build.gradle must not retain -Pplay variant", gradle.contains("hasProperty('play')"));
        assertFalse("DEC-02: app/build.gradle must not retain -Phome variant", gradle.contains("hasProperty('home')"));
        assertFalse("DEC-02: app/build.gradle must not retain Play billing dependency", gradle.contains("billingclient"));
    }

    // ───────────────────────── 6. BydHal Observer Decoupling (Static + Runtime) ─────────────────────────

    @Test
    public void testBydHalObserverDecouplingAndRuntimeDispatch() throws Exception {
        Map<String, Set<String>> graph = buildSubsystemGraph();
        Set<String> halDeps = graph.get("BydHal");
        assertFalse("BydHal must not depend on BydTripLedger", halDeps.contains("BydTripLedger"));
        assertFalse("BydHal must not depend on BydSentryTelemetry", halDeps.contains("BydSentryTelemetry"));
        assertFalse("BydHal must not depend on BydBlindSpotController", halDeps.contains("BydBlindSpotController"));
        assertFalse("BydHal must not depend on BydAutomationEngine", halDeps.contains("BydAutomationEngine"));
        assertFalse("BydHal must not depend on BydEnergyDataSync", halDeps.contains("BydEnergyDataSync"));
        assertFalse("BydHal must not depend on BydClusterHudBridge", halDeps.contains("BydClusterHudBridge"));

        // Verify BydVehicleCoordinator wires the 4 domain observers cleanly
        Set<String> coordDeps = graph.get("BydVehicleCoordinator");
        assertTrue("BydVehicleCoordinator must attach to BydHal", coordDeps.contains("BydHal"));
        assertTrue("BydVehicleCoordinator must wire BydTripLedger", coordDeps.contains("BydTripLedger"));
        assertTrue("BydVehicleCoordinator must wire BydSentryTelemetry", coordDeps.contains("BydSentryTelemetry"));
        assertTrue("BydVehicleCoordinator must wire BydBlindSpotController", coordDeps.contains("BydBlindSpotController"));
        assertTrue("BydVehicleCoordinator must wire BydAutomationEngine", coordDeps.contains("BydAutomationEngine"));

        // Runtime verification: addSnapshotObserver receives snapshots, remove stops delivery
        final AtomicInteger calls = new AtomicInteger(0);
        BydHal.SnapshotObserver probe = new BydHal.SnapshotObserver() {
            @Override
            public void onSnapshot(android.content.Context ctx, BydHal.Snapshot snap) {
                if (snap != null) calls.incrementAndGet();
            }
        };
        BydHal.setDemoMode(true);
        BydHal.addSnapshotObserver(probe);
        BydHal.addSnapshotObserver(probe); // duplicate registration must be idempotent
        try {
            BydHal.Snapshot s1 = BydHal.readSnapshot(null);
            assertTrue("Demo snapshot must be non-null", s1 != null);
            assertEquals("Duplicate registration must still deliver exactly 1 notification", 1, calls.get());

            BydHal.removeSnapshotObserver(probe);
            BydHal.readSnapshot(null);
            assertEquals("Removed observer must not receive further notifications", 1, calls.get());
        } finally {
            BydHal.removeSnapshotObserver(probe);
            BydHal.setDemoMode(false);
        }
    }

    // ───────────────────────── 7. DshGoRuntime Locator Decoupling ─────────────────────────

    @Test
    public void testDshGoRuntimeLocatorDecoupling() throws Exception {
        Map<String, Set<String>> graph = buildSubsystemGraph();
        assertFalse("DshGoVoiceEngine must not reference DshGoService",
            graph.get("DshGoVoiceEngine").contains("DshGoService"));
        assertFalse("DshGoRuntime must not reference DshGoService",
            graph.get("DshGoRuntime").contains("DshGoService"));

        // Runtime verification of active locator registration, CAS clear & non-clobbering
        DshGoRuntime prev = DshGoRuntime.getActive();
        try {
            DshGoRuntime.setActive(null);
            assertNull(DshGoRuntime.getActive());
            DshGoRuntime probe1 = new DshGoRuntime(null, null);
            DshGoRuntime probe2 = new DshGoRuntime(null, null);
            DshGoRuntime.setActive(probe1);
            assertSame(probe1, DshGoRuntime.getActive());
            // Clearing with a different instance must NOT wipe active runtime
            DshGoRuntime.clearActiveIfSame(probe2);
            assertSame(probe1, DshGoRuntime.getActive());
            // Clearing with the matching instance clears atomically
            DshGoRuntime.clearActiveIfSame(probe1);
            assertNull(DshGoRuntime.getActive());
            // Mirage.boxBlur must safely ignore null bitmap
            Mirage.boxBlur(null, 3, 2);
        } finally {
            DshGoRuntime.setActive(prev);
        }
    }

    // ───────────────────────── 8. DiLink Anti-Block Invariants ─────────────────────────

    @Test
    public void testDiLinkAntiBlockManifestAndChineseStrings() throws Exception {
        File repo = resolveRepoRoot();
        String manifest = readUtf8(new File(repo, "app/src/main/AndroidManifest.xml"));
        assertFalse("Default BYD manifest must not declare CATEGORY_HOME",
            manifest.contains("android.intent.category.HOME"));
        assertFalse("Default BYD manifest must not declare REORDER_TASKS",
            manifest.contains("android.permission.REORDER_TASKS"));
        assertFalse("Default BYD manifest must not declare KILL_BACKGROUND_PROCESSES",
            manifest.contains("android.permission.KILL_BACKGROUND_PROCESSES"));

        String zhStrings = readUtf8(new File(repo, "app/src/main/res/values-zh/strings.xml"));
        assertFalse("Chinese strings must not contain forbidden DiLink keyword '桌面'",
            zhStrings.contains("\u684c\u9762"));
    }

    // ───────────────────────── 9. Knowledge Base Integrity ─────────────────────────

    @Test
    public void testKnowledgeBaseIntegrityAndUniqueIds() throws Exception {
        File docsRoot = new File(resolveRepoRoot(), "docs").getCanonicalFile();
        File indexFile = new File(docsRoot, "INDEX.md");
        assertTrue("Canonical docs/INDEX.md must exist", indexFile.isFile());

        List<File> mdFiles = new ArrayList<File>();
        collectMarkdown(docsRoot, mdFiles);
        assertTrue("Expected consolidated docs tree (>= 20 markdown files)", mdFiles.size() >= 20);

        Map<String, List<String>> idOwners = new LinkedHashMap<String, List<String>>();
        List<String> linkErrors = new ArrayList<String>();
        String rootPrefix = docsRoot.getPath() + File.separator;

        for (int i = 0; i < mdFiles.size(); i++) {
            File f = mdFiles.get(i).getCanonicalFile();
            String rel = f.getPath().substring(rootPrefix.length()).replace('\\', '/');
            String text = readUtf8(f);

            // Check frontmatter ID uniqueness
            if (text.startsWith("---\n") || text.startsWith("---\r\n")) {
                int end = text.indexOf("\n---", 3);
                if (end > 0) {
                    String fm = text.substring(4, end);
                    Matcher idm = FM_ID.matcher(fm);
                    if (idm.find()) {
                        String id = idm.group(1);
                        List<String> list = idOwners.get(id);
                        if (list == null) {
                            list = new ArrayList<String>();
                            idOwners.put(id, list);
                        }
                        list.add(rel);
                    }
                }
            }

            // Check links inside docs/
            Matcher lm = MD_LINK.matcher(text);
            while (lm.find()) {
                String raw = lm.group(1).trim();
                if (raw.startsWith("<") && raw.endsWith(">")) {
                    raw = raw.substring(1, raw.length() - 1).trim();
                }
                int sp = raw.indexOf(' ');
                if (sp > 0 && !raw.startsWith("./") && !raw.startsWith("../")) {
                    raw = raw.substring(0, sp);
                }
                int hash = raw.indexOf('#');
                if (hash >= 0) raw = raw.substring(0, hash);
                String target = URLDecoder.decode(raw, "UTF-8");
                if (target.isEmpty()
                        || target.startsWith("http://")
                        || target.startsWith("https://")
                        || target.startsWith("mailto:")) {
                    continue;
                }
                if (ABS_LOCAL_PATH.matcher(target).find()) {
                    linkErrors.add("absolute_local_link: " + rel + " -> " + target);
                    continue;
                }
                File resolved = new File(f.getParentFile(), target).getCanonicalFile();
                String resPath = resolved.getPath();
                if (!resPath.equals(docsRoot.getPath()) && !resPath.startsWith(rootPrefix)) {
                    linkErrors.add("link_outside_root: " + rel + " -> " + target);
                } else if (!resolved.exists()) {
                    linkErrors.add("broken_link: " + rel + " -> " + target);
                }
            }
        }

        assertTrue("Expected at least 19 canonical frontmatter IDs, got " + idOwners.size(),
            idOwners.size() >= 19);

        List<String> dupIds = new ArrayList<String>();
        for (Map.Entry<String, List<String>> e : idOwners.entrySet()) {
            if (e.getValue().size() > 1) {
                dupIds.add(e.getKey() + "=" + e.getValue());
            }
        }
        assertTrue("Duplicate knowledge-base frontmatter IDs: " + dupIds, dupIds.isEmpty());
        assertTrue("Knowledge-base link integrity errors: " + linkErrors, linkErrors.isEmpty());
    }

    private static void collectMarkdown(File dir, List<File> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        Arrays.sort(kids);
        for (int i = 0; i < kids.length; i++) {
            File k = kids[i];
            String n = k.getName();
            if (n.equals(".git") || n.equals("build") || n.equals("node_modules") || n.startsWith(".tmp")) {
                continue;
            }
            if (k.isDirectory()) {
                collectMarkdown(k, out);
            } else if (n.endsWith(".md")) {
                out.add(k);
            }
        }
    }
}
