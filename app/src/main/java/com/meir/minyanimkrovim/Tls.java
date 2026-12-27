package com.meir.minyanimkrovim;

import android.os.Build;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.Socket;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * חיבור מאובטח ל-GitHub ממכשירים ישנים (עד אנדרואיד 7.1). באנדרואיד 8 ומעלה לא נוגעים בכלום.
 *
 * באנדרואיד 4.4 חסרים שלושה דברים:
 * 1. TLS 1.2 קיים אבל כבוי.
 * 2. GitHub מקבל רק צפני GCM. ספריית ההצפנה של המערכת (OpenSSL 1.0.1) יודעת אותם, אבל טבלת השמות של
 *    שכבת ה-Java לא מכירה אותם ולכן אי אפשר לבקש אותם. מוסיפים את השמות לטבלה - בלי לצרף ספרייה.
 * 3. חסרות תעודות השורש שחותמות היום ל-GitHub (גם באנדרואיד 5 עד 7). הן מצורפות ב-roots.pem.
 *
 * האימות נשאר מלא: קודם המערכת (כולל תעודה שהמשתמש התקין, כמו של נטפרי), ורק אם היא לא מכירה את החותם -
 * אותה בדיקה מול התעודות המצורפות. שם השרת נבדק כרגיל על ידי HttpsURLConnection.
 */
final class Tls {
    private Tls() {}

    /** השם ב-Java, והשם ב-OpenSSL. */
    static final String[][] GCM = {
            {"TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256", "ECDHE-ECDSA-AES128-GCM-SHA256"},
            {"TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256", "ECDHE-RSA-AES128-GCM-SHA256"},
            {"TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384", "ECDHE-ECDSA-AES256-GCM-SHA384"},
            {"TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384", "ECDHE-RSA-AES256-GCM-SHA384"},
    };

    private static SSLSocketFactory factory;

    /** לקרוא לפני החיבור. אם משהו נכשל, החיבור נשאר עם ברירת המחדל של המערכת. */
    static synchronized void prepare(HttpsURLConnection c) {
        if (Build.VERSION.SDK_INT >= 26) return;
        try {
            if (factory == null) factory = create();
            c.setSSLSocketFactory(factory);
        } catch (Throwable t) {
            android.util.Log.w("Tls", "חיבור מאובטח: " + t);
        }
    }

    private static SSLSocketFactory create() throws Exception {
        SSLContext ctx = SSLContext.getInstance("TLSv1.2");
        ctx.init(null, new TrustManager[]{new Trust(manager(null), manager(roots()))}, null);
        SSLSocketFactory f = ctx.getSocketFactory();
        return Build.VERSION.SDK_INT < 21 ? new Old(f) : f;
    }

    // ---------- תעודות ----------

    /** null = התעודות של המערכת ושל המשתמש. */
    private static X509TrustManager manager(KeyStore ks) throws Exception {
        TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        f.init(ks);
        for (TrustManager t : f.getTrustManagers()) if (t instanceof X509TrustManager) return (X509TrustManager) t;
        throw new CertificateException("אין בודק תעודות");
    }

    static KeyStore roots() throws Exception {
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        InputStream in = Tls.class.getResourceAsStream("roots.pem");
        if (in == null) throw new IOException("roots.pem");
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        try {
            StringBuilder b = null;
            String l;
            while ((l = r.readLine()) != null) {
                if (l.startsWith("-----BEGIN")) b = new StringBuilder();
                if (b == null) continue;
                b.append(l).append('\n');
                if (l.startsWith("-----END")) {
                    ks.setCertificateEntry("root" + ks.size(), cf.generateCertificate(new ByteArrayInputStream(b.toString().getBytes("US-ASCII"))));
                    b = null;
                }
            }
        } finally {
            r.close();
        }
        return ks;
    }

    /** קודם המערכת, ואם היא דוחה - התעודות המצורפות. מה ששתיהן דוחות נדחה. */
    static final class Trust implements X509TrustManager {
        private final X509TrustManager system, extra;

        Trust(X509TrustManager system, X509TrustManager extra) {
            this.system = system;
            this.extra = extra;
        }

        @Override public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
            try {
                system.checkServerTrusted(chain, auth);
            } catch (CertificateException e) {
                try {
                    extra.checkServerTrusted(chain, auth);
                } catch (CertificateException ignored) {
                    throw e;
                }
            }
        }

        @Override public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException {
            system.checkClientTrusted(chain, auth);
        }

        @Override public X509Certificate[] getAcceptedIssuers() {
            List<X509Certificate> l = new ArrayList<>(Arrays.asList(system.getAcceptedIssuers()));
            l.addAll(Arrays.asList(extra.getAcceptedIssuers()));
            return l.toArray(new X509Certificate[0]);
        }
    }

    // ---------- אנדרואיד 4.4 ----------

    /** צפני GCM ראשונים, ואחריהם מה שהיה פעיל קודם (מסנני רשת ישנים עלולים להזדקק להם). */
    static String[] suites(String[] enabled) {
        Set<String> l = new LinkedHashSet<>();
        for (String[] g : GCM) l.add(g[0]);
        l.addAll(Arrays.asList(enabled));
        return l.toArray(new String[0]);
    }

    /** מוסיף לטבלאות השמות של המערכת את צפני ה-GCM. socket = שקע של המערכת, כדי למצוא את החבילה שלה. */
    @SuppressWarnings("unchecked")
    private static void teachGcm(Socket socket) throws Exception {
        Class<?> n = Class.forName(socket.getClass().getPackage().getName() + ".NativeCrypto", true, socket.getClass().getClassLoader());
        Field f = n.getDeclaredField("STANDARD_TO_OPENSSL_CIPHER_SUITES");
        f.setAccessible(true);
        Map<String, String> toOpenssl = (Map<String, String>) f.get(null);
        f = n.getDeclaredField("OPENSSL_TO_STANDARD_CIPHER_SUITES");
        f.setAccessible(true);
        Map<String, String> toStandard = (Map<String, String>) f.get(null);
        for (String[] g : GCM) {
            toStandard.put(g[1], g[0]);
            toOpenssl.put(g[0], g[1]);
        }
    }

    private static final class Old extends SSLSocketFactory {
        private final SSLSocketFactory base;
        private Boolean gcm;

        Old(SSLSocketFactory base) { this.base = base; }

        private synchronized Socket fix(Socket s) {
            if (!(s instanceof SSLSocket)) return s;
            SSLSocket ss = (SSLSocket) s;
            List<String> p = new ArrayList<>();
            for (String x : ss.getSupportedProtocols()) if (x.startsWith("TLS")) p.add(x);
            ss.setEnabledProtocols(p.toArray(new String[0]));
            if (gcm == null || gcm) {
                try {
                    if (gcm == null) teachGcm(ss);
                    ss.setEnabledCipherSuites(suites(ss.getEnabledCipherSuites()));
                    gcm = true;
                } catch (Throwable t) {
                    gcm = false;
                    android.util.Log.w("Tls", "צפני GCM: " + t);
                }
            }
            return s;
        }

        @Override public String[] getDefaultCipherSuites() { return base.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return base.getSupportedCipherSuites(); }
        @Override public Socket createSocket() throws IOException { return fix(base.createSocket()); }
        @Override public Socket createSocket(Socket s, String host, int port, boolean auto) throws IOException { return fix(base.createSocket(s, host, port, auto)); }
        @Override public Socket createSocket(String host, int port) throws IOException { return fix(base.createSocket(host, port)); }
        @Override public Socket createSocket(String host, int port, InetAddress la, int lp) throws IOException { return fix(base.createSocket(host, port, la, lp)); }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException { return fix(base.createSocket(host, port)); }
        @Override public Socket createSocket(InetAddress a, int port, InetAddress la, int lp) throws IOException { return fix(base.createSocket(a, port, la, lp)); }
    }
}
