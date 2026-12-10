package com.github.ghmxr.apkextractor.utils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ApkSetManifestTest {
    private static final String BASE = "base.apk";
    private static final String SPLIT = "split_config.arm64_v8a.apk";
    private static final String OTHER = "split_config.zh.apk";

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static String digest(char value) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 64; i++) text.append(value);
        return text.toString();
    }

    private static String sha256(byte[] content) throws Exception {
        StringBuilder hex = new StringBuilder();
        for (byte value : java.security.MessageDigest.getInstance("SHA-256").digest(content)) {
            hex.append(String.format("%02x", value));
        }
        return hex.toString();
    }

    private static ApkSetManifest manifest() throws IOException {
        return new ApkSetManifest("com.example.app", 42, "1.2.3 beta", digest('b'),
                new ApkSetManifest.Entry(BASE, digest('a'), 3),
                Arrays.asList(new ApkSetManifest.Entry(SPLIT, digest('c'), 2),
                        new ApkSetManifest.Entry(OTHER, digest('d'), 0)));
    }

    @Test public void roundTripKeepsEveryFieldAndOrder() throws IOException {
        ApkSetManifest parsed = ApkSetManifest.parse(manifest().toText());
        assertEquals("com.example.app", parsed.getPackageName());
        assertEquals(42L, parsed.getVersionCode());
        assertEquals("1.2.3 beta", parsed.getVersionName());
        assertEquals(digest('b'), parsed.getSignerSha256());
        assertEquals(BASE, parsed.getBase().name);
        assertEquals(Arrays.asList(SPLIT, OTHER), Arrays.asList(parsed.getSplits().get(0).name, parsed.getSplits().get(1).name));
        assertEquals(Arrays.asList(BASE, SPLIT, OTHER), Arrays.asList(parsed.entries().get(0).name,
                parsed.entries().get(1).name, parsed.entries().get(2).name));
        assertEquals(manifest().toText(), parsed.toText());
        assertEquals("1.2.3 beta", ApkSetManifest.parse(manifest().toText().replace("\n", "\r\n")).getVersionName());
    }

    @Test public void acceptsAnUnknownSignerButNotAMalformedOne() throws IOException {
        ApkSetManifest unknown = new ApkSetManifest("com.example", 1, "1.0", null,
                new ApkSetManifest.Entry(BASE, digest('a'), 1),
                Collections.singletonList(new ApkSetManifest.Entry(SPLIT, digest('c'), 1)));
        assertNull(ApkSetManifest.parse(unknown.toText()).getSignerSha256());
        assertThrows(IOException.class, () -> new ApkSetManifest("com.example", 1, "1.0", "ABCD",
                new ApkSetManifest.Entry(BASE, digest('a'), 1),
                Collections.singletonList(new ApkSetManifest.Entry(SPLIT, digest('c'), 1))));
    }

    @Test public void rejectsUnsupportedOrEmptyText() throws IOException {
        assertThrows(IOException.class, () -> ApkSetManifest.parse(null));
        assertThrows(IOException.class, () -> ApkSetManifest.parse(""));
        assertThrows(IOException.class, () -> ApkSetManifest.parse(manifest().toText().replace("APPKIT-SET 1", "APPKIT-SET 2")));
        assertThrows(IOException.class, () -> ApkSetManifest.parse("APPKIT-SET\n"));
    }

    @Test public void rejectsIncompleteOrMalformedFields() throws IOException {
        String text = manifest().toText();
        assertThrows(IOException.class, () -> ApkSetManifest.parse(text.replace("package com.example.app\n", "")));
        assertThrows(IOException.class, () -> ApkSetManifest.parse(text.replace("versionCode 42\n", "")));
        assertThrows(IOException.class, () -> ApkSetManifest.parse(text.replace("signer " + digest('b') + "\n", "")));
        assertThrows(IOException.class, () -> ApkSetManifest.parse(text.replace("versionCode 42", "versionCode x")));
        assertThrows(IOException.class, () -> ApkSetManifest.parse(text.replace(digest('a'), "xyz")));
        assertThrows(IOException.class, () -> ApkSetManifest.parse(text.replace(" 3\n", " -1\n")));
        assertThrows(IOException.class, () -> ApkSetManifest.parse(text.replace("base ", "core ")));
        assertThrows(IOException.class, () -> ApkSetManifest.parse(text.replace("split " + SPLIT, "split base.apk")));
        assertThrows(IOException.class, () -> ApkSetManifest.parse(text + "\nextra line\n"));
        assertThrows(IOException.class, () -> ApkSetManifest.parse(text.replace("package com.example.app", "package not a package")));
    }

    @Test public void rejectsSetsWithoutSplitsOrWithUnsafeNames() {
        ApkSetManifest.Entry base = new ApkSetManifest.Entry(BASE, digest('a'), 1);
        assertThrows(IOException.class, () -> new ApkSetManifest("com.example", 1, "1.0", null, base, Collections.emptyList()));
        assertThrows(IOException.class, () -> new ApkSetManifest("com.example", 1, "1.0", null, null,
                Collections.singletonList(new ApkSetManifest.Entry(SPLIT, digest('c'), 1))));
        assertThrows(IOException.class, () -> new ApkSetManifest("com.example", 1, "1.0", null, base,
                Collections.singletonList(new ApkSetManifest.Entry(BASE, digest('c'), 1))));
        for (String unsafe : new String[]{"../evil.apk", "dir/base.apk", "base.txt", "base\\evil.apk", "apk"}) {
            assertThrows(IOException.class, () -> new ApkSetManifest("com.example", 1, "1.0", null, base,
                    Collections.singletonList(new ApkSetManifest.Entry(unsafe, digest('c'), 1))));
        }
        assertThrows(IOException.class, () -> new ApkSetManifest("com.example", -1, "1.0", null, base,
                Collections.singletonList(new ApkSetManifest.Entry(SPLIT, digest('c'), 1))));
    }

    @Test public void verifiesEveryRestoredComponent() throws Exception {
        File base = temporary.newFile(BASE);
        File split = temporary.newFile(SPLIT);
        Files.write(base.toPath(), new byte[]{1, 2, 3});
        Files.write(split.toPath(), new byte[]{4, 5});
        ApkSetManifest set = new ApkSetManifest("com.example", 1, "1.0", null,
                new ApkSetManifest.Entry(BASE, sha256(new byte[]{1, 2, 3}), 3),
                Collections.singletonList(new ApkSetManifest.Entry(SPLIT, sha256(new byte[]{4, 5}), 2)));
        Map<String, ApkSetManifest.Component> restored = new LinkedHashMap<>();
        restored.put(SPLIT, ApkSetManifest.fileComponent(split));
        restored.put(BASE, ApkSetManifest.fileComponent(base));
        List<ApkSetManifest.Component> ordered = set.verifyComponents(restored);
        assertEquals(2, ordered.size());
        assertEquals(3, ordered.get(0).length());
        assertEquals(2, ordered.get(1).length());

        restored.remove(SPLIT);
        assertTrue(assertThrows(IOException.class, () -> set.verifyComponents(restored)).getMessage().contains(SPLIT));
        restored.put(SPLIT, ApkSetManifest.fileComponent(split));
        Files.write(split.toPath(), new byte[]{5, 6});
        assertTrue(assertThrows(IOException.class, () -> set.verifyComponents(restored)).getMessage().contains("digest"));
        Files.write(split.toPath(), new byte[]{4});
        assertTrue(assertThrows(IOException.class, () -> set.verifyComponents(restored)).getMessage().contains("size"));
        assertThrows(IOException.class, () -> set.verifyComponents(null));
    }

    @Test public void unknownLengthIsCheckedByDigestOnly() throws Exception {
        final byte[] content = {7, 8};
        ApkSetManifest.Component unknown = new ApkSetManifest.Component() {
            @Override public long length() { return -1; }
            @Override public InputStream open() { return new ByteArrayInputStream(content); }
        };
        ApkSetManifest.Component empty = new ApkSetManifest.Component() {
            @Override public long length() { return -1; }
            @Override public InputStream open() { return new ByteArrayInputStream(new byte[0]); }

        };
        ApkSetManifest set = new ApkSetManifest("com.example", 1, "1.0", null,
                new ApkSetManifest.Entry(BASE, sha256(content), 99),
                Collections.singletonList(new ApkSetManifest.Entry(SPLIT, sha256(new byte[0]), 5)));
        Map<String, ApkSetManifest.Component> restored = new LinkedHashMap<>();
        restored.put(BASE, unknown);
        restored.put(SPLIT, empty);
        assertEquals(2, set.verifyComponents(restored).size());

        ApkSetManifest.Component truncated = new ApkSetManifest.Component() {
            @Override public long length() { return 1; }
            @Override public InputStream open() { return new ByteArrayInputStream(new byte[]{7}); }
        };
        restored.put(BASE, truncated);
        assertTrue(assertThrows(IOException.class, () -> set.verifyComponents(restored)).getMessage().contains("size"));
        ApkSetManifest.Component unavailable = new ApkSetManifest.Component() {
            @Override public long length() { return 2; }
            @Override public InputStream open() throws IOException { throw new IOException("provider revoked"); }
        };
        restored.put(BASE, unavailable);
        assertThrows(IOException.class, () -> set.verifyComponents(restored));
    }

    @Test public void readsFromAStreamAndRejectsOversizedText() throws Exception {
        assertEquals("com.example.app", ApkSetManifest.read(
                new ByteArrayInputStream(manifest().toText().getBytes("UTF-8"))).getPackageName());
        assertThrows(IOException.class, () -> ApkSetManifest.read(null));
        assertThrows(IOException.class, () -> ApkSetManifest.read(new ByteArrayInputStream(new byte[64 * 1024 + 1])));
        assertFalse(ApkSetManifest.isComponentName("apk"));
    }
}
