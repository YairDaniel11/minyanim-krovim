package com.meir.minyanimkrovim;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Collections;
import java.util.TreeSet;

import javax.net.ssl.X509TrustManager;

import org.junit.Test;

/** Tls: התעודות המצורפות הן בדיוק אלה שנבחרו, ומה ששני הבודקים דוחים נדחה. */
public class TlsTest {
    @Test public void bundledRootsAreExactlyTheKnownOnes() throws Exception {
        KeyStore ks = Tls.roots();
        TreeSet<String> got = new TreeSet<>();
        for (String a : Collections.list(ks.aliases())) {
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(ks.getCertificate(a).getEncoded())) b.append(String.format("%02x", x));
            got.add(b.toString());
        }
        assertEquals(new TreeSet<>(Arrays.asList(
                "96bcec06264976f37460779acf28c5a7cfe8a3c0aae11a8ffcee05c0bddf08c6", // ISRG Root X1
                "69729b8e15a86efc177a57afb7171dfc64add28c2fca8cf1507e34453ccb1470", // ISRG Root X2
                "4ff460d54b9c86dabfbcfc5712e0400d2bed3fbc4d4fbdaa86e06adcd2a9ad7a", // USERTrust ECC
                "e793c9b02fd8aa13e21c31228accb08119643b749c898964b1746d46c3d4cbd2", // USERTrust RSA
                "c90f26f0fb1b4018b22227519b5ca2b53e2ca5b3be5cf18efe1bef47380c5383", // Sectigo E46
                "7bb647a62aeeac88bf257aa522d01ffea395e0ab45c73f93f65654ec38f25a06", // Sectigo R46
                "cb3ccbb76031e5e0138f8dd39a23f9de47ffc35e43c1144cea27d46a5ab1cb5f", // DigiCert Global G2
                "31ad6648f8104138c738f39ea4320133393e3a18cc02296ef97c2ac9ef6731d0"  // DigiCert Global G3
        )), got);
    }

    /** null = מאשר. */
    private static X509TrustManager judge(final CertificateException e, final int[] calls) {
        return new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] c, String a) { }
            @Override public void checkServerTrusted(X509Certificate[] c, String a) throws CertificateException {
                calls[0]++;
                if (e != null) throw e;
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
    }

    @Test public void systemDecidesFirst() throws Exception {
        int[] sys = {0}, extra = {0};
        new Tls.Trust(judge(null, sys), judge(new CertificateException("extra"), extra)).checkServerTrusted(null, "RSA");
        assertArrayEquals(new int[]{1, 0}, new int[]{sys[0], extra[0]});
        new Tls.Trust(judge(new CertificateException("sys"), sys), judge(null, extra)).checkServerTrusted(null, "RSA");
        assertArrayEquals(new int[]{2, 1}, new int[]{sys[0], extra[0]});
    }

    @Test public void rejectedByBothIsRejected() {
        CertificateException first = new CertificateException("sys");
        try {
            new Tls.Trust(judge(first, new int[1]), judge(new CertificateException("extra"), new int[1])).checkServerTrusted(null, "RSA");
        } catch (CertificateException e) {
            assertSame(first, e);
            return;
        }
        fail("תעודה ששני הבודקים דחו התקבלה");
    }

    @Test public void gcmFirstAndNothingLost() {
        String[] s = Tls.suites(new String[]{"A", Tls.GCM[1][0], "B"});
        assertEquals(Tls.GCM.length + 2, s.length);
        assertEquals(Tls.GCM[0][0], s[0]);
        assertEquals("B", s[s.length - 1]);
    }
}
