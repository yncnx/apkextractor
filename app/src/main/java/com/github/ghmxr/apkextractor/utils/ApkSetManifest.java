package com.github.ghmxr.apkextractor.utils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 版本化的 APK 集合清单：记录 base 与已安装拆分包的文件名、摘要，以及包名、版本和签名。
 * 只接受本应用写出的格式；解析失败即视为没有可用的集合清单，不会退化为逐个安装。
 */
public final class ApkSetManifest {
    public static final String ENTRY_NAME = "apkkit-set.txt";
    public static final int FORMAT = 1;
    private static final String HEADER = "APPKIT-SET";
    private static final int MAX_BYTES = 64 * 1024;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    /** 集合中的一个 APK 组件。 */
    public static final class Entry {
        public final String name;
        public final String sha256;
        public final long size;

        public Entry(String name, String sha256, long size) {
            this.name = name;
            this.sha256 = sha256;
            this.size = size;
        }
    }

    /** 已恢复到本机、可重新读取的组件。 */
    public interface Component {
        long length();

        InputStream open() throws IOException;
    }

    private final String packageName;
    private final long versionCode;
    private final String versionName;
    private final String signerSha256;
    private final Entry base;
    private final List<Entry> splits;

    public ApkSetManifest(String packageName, long versionCode, String versionName, String signerSha256,
                          Entry base, List<Entry> splits) throws IOException {
        if (packageName == null || !PACKAGE.matcher(packageName).matches()) {
            throw new IOException("Invalid package name in the APK set manifest");
        }
        if (versionCode < 0) throw new IOException("Invalid version code in the APK set manifest");
        if (versionName == null) throw new IOException("Missing version name in the APK set manifest");
        if (signerSha256 != null && !SHA256.matcher(signerSha256).matches()) {
            throw new IOException("Invalid signer digest in the APK set manifest");
        }
        if (base == null || splits == null || splits.isEmpty()) {
            throw new IOException("An APK set needs a base APK and at least one split");
        }
        Set<String> names = new LinkedHashSet<>();
        for (Entry entry : entriesOf(base, splits)) {
            if (entry == null || !isComponentName(entry.name) || entry.sha256 == null
                    || !SHA256.matcher(entry.sha256).matches() || entry.size < 0) {
                throw new IOException("Invalid component in the APK set manifest");
            }
            if (!names.add(entry.name)) {
                throw new IOException("Duplicate component in the APK set manifest: " + entry.name);
            }
        }
        this.packageName = packageName;
        this.versionCode = versionCode;
        this.versionName = versionName;
        this.signerSha256 = signerSha256;
        this.base = base;
        this.splits = Collections.unmodifiableList(new ArrayList<>(splits));
    }

    private static List<Entry> entriesOf(Entry base, List<Entry> splits) {
        List<Entry> all = new ArrayList<>(splits.size() + 1);
        all.add(base);
        all.addAll(splits);
        return all;
    }

    static boolean isComponentName(String name) {
        if (name == null || name.length() > 255 || name.length() < 5) return false;
        if (!name.regionMatches(true, name.length() - 4, ".apk", 0, 4)) return false;
        if (".".equals(name) || "..".equals(name)) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || Character.isISOControl(c)) return false;
        }
        return true;
    }

    public String getPackageName() {
        return packageName;
    }

    public long getVersionCode() {
        return versionCode;
    }

    public String getVersionName() {
        return versionName;
    }

    /** 写入时记录的签名者证书 SHA-256；无法读取时为 null。 */
    public String getSignerSha256() {
        return signerSha256;
    }

    public Entry getBase() {
        return base;
    }

    public List<Entry> getSplits() {
        return splits;
    }

    /** base 在前，拆分包按清单顺序在后。 */
    public List<Entry> entries() {
        return Collections.unmodifiableList(entriesOf(base, splits));
    }

    public String toText() {
        StringBuilder text = new StringBuilder();
        text.append(HEADER).append(' ').append(FORMAT).append('\n');
        text.append("package ").append(encode(packageName)).append('\n');
        text.append("versionCode ").append(versionCode).append('\n');
        text.append("versionName ").append(encode(versionName)).append('\n');
        text.append("signer ").append(signerSha256 == null ? "-" : signerSha256).append('\n');
        for (Entry entry : entries()) {
            text.append(entry == base ? "base " : "split ").append(encode(entry.name)).append(' ')
                    .append(entry.sha256).append(' ').append(entry.size).append('\n');
        }
        return text.toString();
    }

    public static ApkSetManifest parse(String text) throws IOException {
        if (text == null) throw new IOException("The APK set manifest is empty");
        String[] lines = text.split("\n", -1);
        String header = lines.length == 0 ? "" : trimCarriageReturn(lines[0]);
        if (!header.equals(HEADER + " " + FORMAT)) {
            throw new IOException("Unsupported APK set manifest format");
        }
        String packageName = null;
        String versionName = null;
        String signer = null;
        long versionCode = -1;
        Entry base = null;
        List<Entry> splits = new ArrayList<>();
        boolean signerSeen = false;
        boolean ended = false;
        for (int i = 1; i < lines.length; i++) {
            String line = trimCarriageReturn(lines[i]);
            if (line.isEmpty()) {
                if (i != lines.length - 1) throw new IOException("Unexpected empty line in the APK set manifest");
                ended = true;
                continue;
            }
            if (ended) throw new IOException("Unexpected content after the APK set manifest");
            String[] tokens = line.split(" ", -1);
            switch (tokens[0]) {
                case "package":
                    require(tokens.length == 2, tokens);
                    if (packageName != null) throw new IOException("Duplicate package in the APK set manifest");
                    packageName = decode(tokens[1]);
                    break;
                case "versionCode":
                    require(tokens.length == 2, tokens);
                    if (versionCode >= 0) throw new IOException("Duplicate version code in the APK set manifest");
                    versionCode = number(tokens[1], "version code");
                    break;
                case "versionName":
                    require(tokens.length == 2, tokens);
                    if (versionName != null) throw new IOException("Duplicate version name in the APK set manifest");
                    versionName = decode(tokens[1]);
                    break;
                case "signer":
                    require(tokens.length == 2, tokens);
                    if (signerSeen) throw new IOException("Duplicate signer in the APK set manifest");
                    signerSeen = true;
                    signer = "-".equals(tokens[1]) ? null : tokens[1];
                    break;
                case "base":
                    require(tokens.length == 4, tokens);
                    if (base != null) throw new IOException("Duplicate base APK in the APK set manifest");
                    base = entry(tokens);
                    break;
                case "split":
                    require(tokens.length == 4, tokens);
                    splits.add(entry(tokens));
                    break;
                default:
                    throw new IOException("Unknown field in the APK set manifest");
            }
        }
        if (packageName == null || versionCode < 0 || versionName == null || !signerSeen || base == null) {
            throw new IOException("Incomplete APK set manifest");
        }
        return new ApkSetManifest(packageName, versionCode, versionName, signer, base, splits);
    }

    /** 读取清单条目；超过上限即拒绝，不解压或缓存正文。 */
    public static ApkSetManifest read(InputStream input) throws IOException {
        if (input == null) throw new IOException("The APK set manifest is missing");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int length;
        while ((length = input.read(chunk)) != -1) {
            if (buffer.size() + length > MAX_BYTES) throw new IOException("The APK set manifest is too large");
            buffer.write(chunk, 0, length);
        }
        return parse(new String(buffer.toByteArray(), "UTF-8"));
    }

    /**
     * 核对每个组件都存在、可读且与清单一致。长度未知（返回负数）的组件只核对摘要。
     *
     * @return 按清单顺序排列的组件，base 在前
     */
    public List<Component> verifyComponents(Map<String, ? extends Component> restored) throws IOException {
        if (restored == null) throw new IOException("No restored APK components");
        List<Component> ordered = new ArrayList<>();
        for (Entry entry : entries()) {
            Component component = restored.get(entry.name);
            if (component == null) throw new IOException("The APK set is missing a component: " + entry.name);
            long size = component.length();
            if (size >= 0 && size != entry.size) {
                throw new IOException("APK set component size differs: " + entry.name);
            }
            if (!entry.sha256.equals(sha256(component))) {
                throw new IOException("APK set component digest differs: " + entry.name);
            }
            ordered.add(component);
        }
        return ordered;
    }

    public static Component fileComponent(final File file) {
        return new Component() {
            @Override public long length() {
                return file.length();
            }

            @Override public InputStream open() throws IOException {
                return new FileInputStream(file);
            }
        };
    }

    private static String sha256(Component component) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is unavailable", e);
        }
        try (InputStream input = component.open()) {
            if (input == null) throw new IOException("APK set component could not be opened");
            byte[] buffer = new byte[64 * 1024];
            int length;
            while ((length = input.read(buffer)) != -1) digest.update(buffer, 0, length);
        }
        StringBuilder hex = new StringBuilder();
        for (byte value : digest.digest()) hex.append(String.format("%02x", value));
        return hex.toString();
    }

    private static String trimCarriageReturn(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    private static Entry entry(String[] tokens) throws IOException {
        return new Entry(decode(tokens[1]), tokens[2], number(tokens[3], "component size"));
    }

    private static void require(boolean condition, String[] tokens) throws IOException {
        if (!condition) throw new IOException("Malformed field in the APK set manifest: " + tokens[0]);
    }

    private static long number(String token, String what) throws IOException {
        try {
            return Long.parseLong(token);
        } catch (NumberFormatException e) {
            throw new IOException("Invalid " + what + " in the APK set manifest");
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (IOException e) {
            throw new IllegalStateException("UTF-8 is unavailable", e);
        }
    }

    private static String decode(String token) throws IOException {
        try {
            return URLDecoder.decode(token, "UTF-8");
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid text in the APK set manifest", e);
        }
    }
}
