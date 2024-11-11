package com.openreconcile.plugin.api;

/** The file name and the first bytes of a file, enough for a plugin to decide whether it can read it. */
public record FileSample(String filename, byte[] firstBytes) {
    public FileSample {
        filename = filename == null ? "" : filename;
        firstBytes = firstBytes == null ? new byte[0] : firstBytes.clone();
    }

    @Override
    public byte[] firstBytes() {
        return firstBytes.clone();
    }
}
