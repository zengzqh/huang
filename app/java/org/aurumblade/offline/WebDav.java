package org.aurumblade.offline;

import java.io.InputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.net.ssl.HttpsURLConnection;

final class WebDav {
    static URL destination(String directory, String name) throws IOException {
        if (!name.matches("[A-Za-z0-9_-]{1,100}\\.zip")) throw new IllegalArgumentException();
        URI uri = URI.create(directory);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null ||
                uri.getPort() == 0 || uri.getPort() > 65535 ||
                uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null)
            throw new IllegalArgumentException();
        return URI.create(uri.toASCIIString() + (directory.endsWith("/") ? "" : "/") + name).toURL();
    }

    private static HttpsURLConnection open(URL url, String user, String password) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(20000);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        byte[] credentials = (user + ":" + password).getBytes(StandardCharsets.UTF_8);
        connection.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials));
        return connection;
    }

    static SaveParts download(URL url, String user, String password) throws IOException {
        HttpsURLConnection connection = open(url, user, password);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("HTTP " + connection.getResponseCode());
            try (InputStream in = connection.getInputStream()) {
                return SaveParts.unpack(SaveParts.limited(in, 256 * 1024));
            }
        } finally { connection.disconnect(); }
    }

    static int upload(URL url, String user, String password, byte[] zip) throws IOException {
        HttpsURLConnection connection = open(url, user, password);
        try {
            connection.setRequestMethod("PUT");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(zip.length);
            connection.setRequestProperty("Content-Type", "application/zip");
            connection.setRequestProperty("If-None-Match", "*");
            try (OutputStream out = connection.getOutputStream()) { out.write(zip); }
            return connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
    }
}
