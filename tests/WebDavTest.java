package org.aurumblade.offline;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class WebDavTest {
    public static void main(String[] args) throws Exception {
        for (String address : new String[]{"http://example.org", "https://a:b@example.org/",
                "https://example.org/?secret", "https://example.org/#folder", "https://"}) {
            try {
                WebDav.destination(address, "test.zip");
                throw new AssertionError(address);
            } catch (IllegalArgumentException expected) { }
        }
        if (!WebDav.destination("https://example.org/dav/存档", "test.zip").toString()
                .equals("https://example.org/dav/%E5%AD%98%E6%A1%A3/test.zip")) throw new AssertionError();
        File root = Files.createTempDirectory("backup-test").toFile();
        try {
            for (String name : new String[]{"list", "shareGData", "tempdata", "bladex.png", ".save0.new", "unrelated"})
                Files.write(new File(root, name).toPath(), new byte[]{1});
            if (WebDav.snapshot(root) != null) throw new AssertionError("No character slot");
            Files.write(new File(root, "save2").toPath(), new byte[]{42});
            byte[] snapshot = WebDav.snapshot(root);
            Set<String> names = new HashSet<>();
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(snapshot))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    names.add(entry.getName());
                    if (entry.getName().equals("save2") && zip.read() != 42) throw new AssertionError();
                }
            }
            if (!names.equals(Set.of("list", "shareGData", "tempdata", "bladex.png", "save2"))) throw new AssertionError(names);
            if (args.length != 0 && WebDav.upload(WebDav.destination(args[0], "test.zip"),
                    "test", "test", snapshot) != 201) throw new AssertionError("PUT");
        } finally {
            for (File file : root.listFiles()) Files.delete(file.toPath());
            Files.delete(root.toPath());
        }
    }
}
