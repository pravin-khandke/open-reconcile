package com.openreconcile.ingest;

/** Cleans a user supplied file name. The result is for display and plugin selection only, never a path. */
public final class ImportFileNames {
    static final int MAX = 255;

    private ImportFileNames() {}

    public static String sanitize(String raw) {
        if (raw == null) return "unnamed";
        int cut = Math.max(raw.lastIndexOf('/'), raw.lastIndexOf('\\'));
        String s = raw.substring(cut + 1);
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isISOControl(c)) sb.append(c);
        }
        s = sb.toString().trim();
        if (s.isEmpty() || s.equals(".") || s.equals("..")) return "unnamed";
        if (s.length() > MAX) {
            int dot = s.lastIndexOf('.');
            String ext = dot >= 0 && s.length() - dot <= 16 ? s.substring(dot) : "";
            s = s.substring(0, MAX - ext.length()) + ext;
        }
        return s;
    }
}
