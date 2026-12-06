package com.goreecloud.apkinstaller.verifierprobe;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public final class PackageGuardAppProbe extends Instrumentation {
    private static final String PKG = "com.goreecloud.apkinstaller.verifierprobe";
    private static final String[] FIXTURES = {"positive.apk", "other.apk", "tampered.apk", "certificate.txt"};
    private int expectedApi;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        String api = args == null ? null : args.getString("expectedApi");
        expectedApi = "26".equals(api) ? 26 : "35".equals(api) ? 35 : -1;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        File dir = null;
        int code = Activity.RESULT_CANCELED;
        try {
            Context ctx = getTargetContext();
            if (!PKG.equals(ctx.getPackageName()) || !PKG.equals(getContext().getPackageName())
                    || Build.VERSION.SDK_INT != expectedApi || Process.myUid() < 10000
                    || !(Build.FINGERPRINT.contains("generic") || Build.FINGERPRINT.contains("sdk_gphone"))) {
                throw new IllegalStateException("Unexpected probe application context");
            }
            if (ctx.checkSelfPermission("android.permission.INTERNET") ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED) {
                throw new IllegalStateException("Unexpected network permission");
            }
            File candidate = new File(ctx.getCacheDir(), "synthetic-probe");
            if (!candidate.mkdir()) throw new IllegalStateException("Probe cache already exists");
            // Own this directory only after exclusive creation succeeds.
            dir = candidate;
            for (String name : FIXTURES) {
                File target = new File(dir, name);
                if (!target.createNewFile()) throw new IllegalStateException("Existing fixture");
                try (InputStream in = ctx.getAssets().open(name);
                     FileOutputStream out = new FileOutputStream(target)) {
                    byte[] bytes = new byte[8192];
                    int total = 0, count;
                    while ((count = in.read(bytes)) != -1) {
                        total += count;
                        if (total > 1048576) throw new IllegalStateException("Fixture too large");
                        out.write(bytes, 0, count);
                    }
                }
            }
            String cert = new String(Files.readAllBytes(new File(dir, "certificate.txt").toPath()),
                    StandardCharsets.US_ASCII).trim();
            PackageGuardApiProbe.main(new String[] {new File(dir, FIXTURES[0]).getPath(),
                    new File(dir, FIXTURES[1]).getPath(), new File(dir, FIXTURES[2]).getPath(), cert});
            result.putString("stream", "\nPACKAGEGUARD_APP: API" + expectedApi +
                    " 9/9 sandbox assertions passed\n");
            code = Activity.RESULT_OK;
        } catch (Throwable error) {
            result.putString("stream", "\nPACKAGEGUARD_APP_FAILED: " + error.getClass().getSimpleName() + "\n");
        } finally {
            if (dir != null && dir.isDirectory()) {
                for (String name : FIXTURES) {
                    File f = new File(dir, name);
                    if (f.exists() && !f.delete()) code = Activity.RESULT_CANCELED;
                }
                if (!dir.delete()) code = Activity.RESULT_CANCELED;
            }
        }
        finish(code, result);
    }
}
