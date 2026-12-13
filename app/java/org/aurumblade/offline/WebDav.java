package org.aurumblade.offline;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.net.ssl.HttpsURLConnection;

final class WebDav {
    private static final String[] FILES = {
            "save0", "save1", "save2", "list", "shareData", "option", "joypadData",
            // All three wallet records are required or the game resets Gems on load.
            "shareGData", "tempdata", "bladex.png"
    };

    static URL destination(String directory, String name) throws IOException {
        URI uri = URI.create(directory);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null ||
                uri.getPort() == 0 || uri.getPort() > 65535 ||
                uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null)
            throw new IllegalArgumentException();
        return URI.create(uri.toASCIIString() + (directory.endsWith("/") ? "" : "/") + name).toURL();
    }

    // Snapshot completed saves only. Never include temporary writes or other app files.
    static byte[] snapshot(File root) throws IOException {
        boolean found = false;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (String name : FILES) {
                File file = new File(root, name);
                if (!file.isFile() || file.length() == 0) continue;
                if (name.startsWith("save")) found = true;
                zip.putNextEntry(new ZipEntry(name));
                Files.copy(file.toPath(), zip);
                zip.closeEntry();
            }
        }
        return found ? bytes.toByteArray() : null;
    }

    static int upload(URL url, String user, String password, byte[] zip) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
        try {
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(20000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("PUT");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(zip.length);
            connection.setRequestProperty("Content-Type", "application/zip");
            connection.setRequestProperty("If-None-Match", "*");
            byte[] credentials = (user + ":" + password).getBytes(StandardCharsets.UTF_8);
            connection.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials));
            try (OutputStream out = connection.getOutputStream()) { out.write(zip); }
            return connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
    }
}
