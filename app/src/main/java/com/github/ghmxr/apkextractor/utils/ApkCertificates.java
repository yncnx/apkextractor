package com.github.ghmxr.apkextractor.utils;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Locale;

/** 签名证书的解析与指纹；不依赖 Android，可在 JVM 中单独测试。 */
public final class ApkCertificates {
    private ApkCertificates() {
    }

    public static X509Certificate parse(byte[] der) throws Exception {
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        return (X509Certificate) factory.generateCertificate(new ByteArrayInputStream(der));
    }

    /** 返回 [主体, 签发者, 序列号, 生效时间, 失效时间]。 */
    public static String[] describe(X509Certificate certificate) {
        return new String[]{
                certificate.getSubjectDN().toString(),
                certificate.getIssuerDN().toString(),
                certificate.getSerialNumber().toString(),
                certificate.getNotBefore().toString(),
                certificate.getNotAfter().toString()
        };
    }

    public static String fingerprint(byte[] der, String algorithm) throws Exception {
        return hex(MessageDigest.getInstance(algorithm).digest(der));
    }

    public static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) builder.append(String.format(Locale.US, "%02x", value & 0xff));
        return builder.toString();
    }
}
