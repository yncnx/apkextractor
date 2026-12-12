package com.github.ghmxr.apkextractor.utils;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.util.Base64;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ApkCertificatesTest {
    // 仅用于测试的自签名证书（CN=APK Kit Q1 Test），生成后废弃私钥。
    private static final String DER = "MIIDNDCCAhygAwIBAgIJAJqC6o/UVAOyMA0GCSqGSIb3DQEBDAUAMEgxCzAJBgNVBAYTAkNOMRAwDgYDVQQKEwdBUEsgS2l0MQ0wCwYDVQQLEwRUZXN0MRgwFgYDVQQDEw9BUEsgS2l0IFExIFRlc3QwHhcNMjYxMjEyMDk1MzM2WhcNMzYxMjA5MDk1MzM2WjBIMQswCQYDVQQGEwJDTjEQMA4GA1UEChMHQVBLIEtpdDENMAsGA1UECxMEVGVzdDEYMBYGA1UEAxMPQVBLIEtpdCBRMSBUZXN0MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAtkeuzX7edUJx5TVM4rSkOZZgPVowiFGmLr0touwZzp5kk6v4wVxva8fm3zXy1HSp/I2FcxcxeioWPshlonBul1Wv5al05lebRzaKqndx1iERfwNGHLZvWAftAIg/q52aa77q4vna4fUfjgRg51039HYU4LHEGaWQD0FyMvQj029xisDVz9806bSduB4SdEQe02OUY27kFaux5mLj8UyDMoHi5HfX7nbZDFOcekuFhMZVf8+ju+uUoTN3vQjm9OYb3SmoBO1+hNVLMas81gUTuHooTdai6/JeVXR016nikJwE7MmdjU0YSjvC+9t47PS7E9dkTAhy3dJj/a1qTlSDJQIDAQABoyEwHzAdBgNVHQ4EFgQUrt22nyOB//bd6A/Tfg7pogEYmnswDQYJKoZIhvcNAQEMBQADggEBAETJzfrstGLNS1PCzIEqXOYcqQ3kfwhRdsxSdHHnq/favPKaMXjj4vtH3iLz9ny7AfGJJA2ofJf/aHLWwsr7dfMFfXJtE1ZDAxYp9cvMBGVvaKWoZMvjOqBOQyqPhO6B+pGEm3GIFky0VT/aweRqvNwS1GzRC91EcKfZnlkMm3quYzDtTUuX7J6zRCUmlRSfmtZ/r5EVXw5dMoAEnyZ6MILcmV9t7PFWKX5nTXViBGEMjuDcatkmZN6DF7I98JBKvlrwACwrj0JgI81dPwuZsvxMYcWDZ2SwmNAkOG5dYne8Ugix+pHpuJ62zSGAUVf6yr+9aqfe0WwJ9Fokd7cT5P8=";

    @Test
    public void hexUsesLowerCasePairs() {
        assertEquals("000fff", ApkCertificates.hex(new byte[]{0x00, 0x0f, (byte) 0xff}));
        assertEquals("", ApkCertificates.hex(new byte[0]));
    }

    @Test
    public void fingerprintMatchesKnownVector() throws Exception {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                ApkCertificates.fingerprint("abc".getBytes(StandardCharsets.UTF_8), "SHA-256"));
    }

    @Test
    public void describesTheEmbeddedCertificate() throws Exception {
        byte[] der = Base64.getDecoder().decode(DER);
        X509Certificate certificate = ApkCertificates.parse(der);
        String[] fields = ApkCertificates.describe(certificate);
        assertEquals(5, fields.length);
        for (String field : fields) assertFalse(field.isEmpty());
        assertTrue(fields[0].contains("CN=APK Kit Q1 Test"));
        assertEquals(fields[0], fields[1]);
        assertEquals("04ada67733fe24a53daa0f18f0e977865f82022088e04ae9ff95fe627f886236",
                ApkCertificates.fingerprint(der, "SHA-256"));
    }

    @Test
    public void rejectsDataThatIsNotACertificate() {
        assertThrows(Exception.class, () -> ApkCertificates.parse(new byte[]{1, 2, 3}));
    }
}
