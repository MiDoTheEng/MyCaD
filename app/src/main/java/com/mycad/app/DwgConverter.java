package com.mycad.app;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

/**
 * Converts DWG to DXF on the device with LibreDWG's dwg2dxf (GPL-3.0-or-later), which is
 * cross-compiled in CI and shipped as lib/<abi>/libdwg2dxf.so. Runs offline in a child process,
 * so a crash in the converter cannot take the app down.
 */
final class DwgConverter {
    private DwgConverter() {}

    static boolean isDwg(byte[] b) {
        if (b.length < 6) return false;
        String h = new String(b, 0, 6, StandardCharsets.ISO_8859_1);
        return h.startsWith("AC10") || h.startsWith("AC1.") || h.startsWith("AC2.") || h.startsWith("MC0.");
    }

    /** Human name of the DWG release from its header. */
    static String version(byte[] b) {
        String h = new String(b, 0, Math.min(6, b.length), StandardCharsets.ISO_8859_1);
        switch (h) {
            case "AC1009": return "AutoCAD R11/R12";
            case "AC1012": return "AutoCAD R13";
            case "AC1014": return "AutoCAD R14";
            case "AC1015": return "AutoCAD 2000–2002";
            case "AC1018": return "AutoCAD 2004–2006";
            case "AC1021": return "AutoCAD 2007–2009";
            case "AC1024": return "AutoCAD 2010–2012";
            case "AC1027": return "AutoCAD 2013–2017";
            case "AC1032": return "AutoCAD 2018 or newer";
            default: return "DWG " + h;
        }
    }

    static boolean available(Context c) {
        return new File(c.getApplicationInfo().nativeLibraryDir, "libdwg2dxf.so").exists();
    }

    /** Returns the DXF text. Throws with a readable message on failure. */
    static byte[] toDxf(Context c, byte[] dwg) throws IOException {
        File exe = new File(c.getApplicationInfo().nativeLibraryDir, "libdwg2dxf.so");
        if (!exe.exists()) throw new IOException("The DWG engine is not included in this build of MyCaD.");
        File dir = new File(c.getCacheDir(), "dwg");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("Cannot create a temporary folder.");
        File in = new File(dir, "input.dwg"), out = new File(dir, "output.dxf");
        //noinspection ResultOfMethodCallIgnored
        out.delete();
        try (FileOutputStream o = new FileOutputStream(in)) { o.write(dwg); }
        Process p = new ProcessBuilder(exe.getAbsolutePath(), "-y", "-o", out.getAbsolutePath(), in.getAbsolutePath())
                .directory(dir).redirectErrorStream(true).start();
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        Thread drain = new Thread(() -> {
            try (InputStream s = p.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = s.read(buf)) > 0) if (log.size() < 64 * 1024) log.write(buf, 0, n);
            } catch (IOException ignored) { }
        });
        drain.start();
        try {
            if (!p.waitFor(240, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IOException("The DWG took too long to convert (over 4 minutes).");
            }
            drain.join(2000);
        } catch (InterruptedException e) {
            p.destroyForcibly();
            throw new IOException("Conversion was interrupted.");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            in.delete();
        }
        if (!out.exists() || out.length() == 0) {
            String msg = log.toString("UTF-8").trim();
            if (msg.length() > 600) msg = msg.substring(msg.length() - 600);
            throw new IOException("The DWG could not be converted (exit code " + p.exitValue() + ").\n\n" + msg);
        }
        byte[] dxf = Files.readAllBytes(out.toPath());
        //noinspection ResultOfMethodCallIgnored
        out.delete();
        return dxf;
    }
}
