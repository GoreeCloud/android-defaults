import com.android.apksig.ApkVerifier;
import java.io.File;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.List;

/** Standalone JVM compatibility probe. Never packaged into the Android app. */
class PackageGuardApiProbe {
    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
    private static String digest(X509Certificate cert) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
        StringBuilder hex = new StringBuilder();
        for (byte b : bytes) hex.append(String.format("%02x", b & 0xff));
        return hex.toString();
    }
    private static ApkVerifier.Result inspect(File file, int api) throws Exception {
        return new ApkVerifier.Builder(file).setMinCheckedPlatformVersion(api)
                .setMaxCheckedPlatformVersion(api).build().verify();
    }
    public static void main(String[] args) throws Exception {
        require(args.length == 4, "Expected synthetic positive, other, tampered and expected certificate");
        File first = new File(args[0]), other = new File(args[1]), bad = new File(args[2]);
        for (File file : new File[] { first, other, bad }) {
            require(file.isFile() && file.length() > 0 && file.length() <= 1048576,
                    "Fixture size outside limit");
        }
        require(args[3].matches("[0-9a-f]{64}"), "Invalid expected certificate");
        for (int api : new int[] {26, 28, 35}) {
            ApkVerifier.Result valid = inspect(first, api);
            require(valid.isVerified() && !valid.containsErrors(), "Positive fixture not verified");
            List<X509Certificate> certs = valid.getSignerCertificates();
            require(certs.size() == 1 && digest(certs.get(0)).equals(args[3]),
                    "Positive signer differs from SDK oracle");
            ApkVerifier.Result unrelated = inspect(other, api);
            require(unrelated.isVerified() && !unrelated.containsErrors() &&
                    unrelated.getSignerCertificates().size() == 1 &&
                    !digest(unrelated.getSignerCertificates().get(0)).equals(args[3]),
                    "Independent signer not distinguished");
            ApkVerifier.Result invalid = inspect(bad, api);
            require(!invalid.isVerified(), "Tampered fixture accepted");
            System.out.println("PASS API " + api + " positive / unrelated / tampered");
        }
        System.out.println("PACKAGEGUARD_API: 9/9 JVM assertions passed; no Android runtime verdict");
    }
}
