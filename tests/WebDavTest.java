package org.aurumblade.offline;

import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class WebDavTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void write(File root, String name, int size, int value) throws IOException {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte)value);
        Files.write(new File(root, name).toPath(), bytes);
    }
    private static byte[] read(File root, String name) throws IOException {
        return Files.readAllBytes(new File(root, name).toPath());
    }
    private static void invalid(String name, int length) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(new byte[length]);
        }
        try { SaveParts.unpack(bytes.toByteArray()); throw new AssertionError(name); }
        catch (IOException expected) { }
    }
    public static void main(String[] args) throws Exception {
        for (String address : new String[]{"http://example.org", "https://a:b@example.org/",
                "https://example.org/?secret", "https://example.org/#folder", "https://"}) {
            try {
                WebDav.destination(address, "test.zip");
                throw new AssertionError(address);
            } catch (IllegalArgumentException expected) { }
        }
        check(WebDav.destination("https://example.org/dav/存档", "test.zip").toString()
                .equals("https://example.org/dav/%E5%AD%98%E6%A1%A3/test.zip"));
        invalid("../list", 148);
        invalid("save1", 18841);
        invalid("option", 17);
        invalid("shareGData", 8); // incomplete wallet
        File root = Files.createTempDirectory("backup-test").toFile();
        try {
            write(root, "unrelated", 3, 2);
            check(SaveParts.local(root).available() == 0);
            byte[] index = new byte[148];
            for (int i = 0; i < 3; i++) {
                index[i * 5] = (byte)(14 + i);
                index[15 + i * 20] = (byte)(70 + i);
                index[75 + i * 8] = (byte)(80 + i);
                index[99 + i * 16] = (byte)(90 + i);
                write(root, "save" + i, 18840, 10 + i);
            }
            Files.write(new File(root, "list").toPath(), index);
            write(root, "shareGData", 8, 10);
            write(root, "bladex.png", 24, 11);
            write(root, "tempdata", 256, 12);
            write(root, "option", 18, 13);
            write(root, "shareData", 4555, 14);
            SaveParts all = SaveParts.local(root);
            check(all.available() == 63);
            check(SaveParts.unpack(all.pack(32)).available() == 32);
            byte[] partial = all.pack(2 | 16);
            SaveParts remote = SaveParts.unpack(partial);
            check(remote.available() == (2 | 16));
            for (int i = 0; i < 3; i++) write(root, "save" + i, 18840, 22);
            write(root, "list", 148, 0);
            write(root, "tempdata", 256, 99);
            remote.restore(root, 2);
            byte[] merged = read(root, "list");
            check(merged[5] == 15 && merged[35] == 71 && merged[83] == 81 && merged[115] == 91);
            check(merged[0] == 0 && merged[10] == 0 && merged[99] == 0 && merged[131] == 0);
            check(read(root, "save1")[0] == 11 && read(root, "save0")[0] == 22 && read(root, "save2")[0] == 22);
            check(read(root, "tempdata")[0] == 99);
            remote.restore(root, 16);
            check(read(root, "tempdata")[0] == 12 && Arrays.equals(merged, read(root, "list")));
            write(root, ".restore-option", 18, 50);
            write(root, ".restore", 1, 1);
            SaveParts.recover(root);
            check(read(root, "option")[0] == 50 && !new File(root, ".restore").exists());
            if (args.length != 0) {
                java.net.URL url = WebDav.destination(args[0], "test.zip");
                check(WebDav.upload(url, "test", "test", partial) == 201);
                check(WebDav.download(url, "test", "test").available() == (2 | 16));
            }
        } finally {
            for (File file : root.listFiles()) Files.delete(file.toPath());
            Files.delete(root.toPath());
        }
    }
}
