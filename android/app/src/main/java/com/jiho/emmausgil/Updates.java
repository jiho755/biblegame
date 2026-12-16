package com.jiho.emmausgil;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * 다시 설치하지 않고 게임 파일을 새것으로 바꾼다.
 * 앱에 든 파일(assets)을 바탕으로 두고, 바뀐 파일만 받아 web/버전 폴더에 쌓는다.
 * 목록의 sha256과 모두 맞을 때만 쓰고, 새 버전이 두 번 연달아 열리지 않으면 버리고 앱에 든 파일로 돌아간다.
 */
final class Updates {
    /** 이 앱이 할 수 있는 기능 번호. 목록이 더 높은 번호를 요구하면 스토어 업데이트가 필요하다는 뜻이라 받지 않는다. */
    static final int NATIVE = 1;
    private static final String LIST = "files.txt";
    private static final int MAX = 20 * 1024 * 1024;

    /** 앱에 든 파일을 여는 방법. */
    interface Base {
        InputStream open(String path) throws IOException;
    }

    private static final class Listing {
        int version;
        int needs;
        final Map<String, String> sha = new LinkedHashMap<>();

        static Listing read(InputStream in) throws IOException {
            String[] rows = new String(all(in), StandardCharsets.UTF_8).split("\n");
            Listing l = new Listing();
            try {
                String[] head = rows[0].trim().split(" ");
                l.version = Integer.parseInt(head[0]);
                l.needs = Integer.parseInt(head[1]);
            } catch (RuntimeException e) {
                throw new IOException("목록을 읽지 못함", e);
            }
            for (int i = 1; i < rows.length; i++) {
                String r = rows[i].trim();
                if (r.isEmpty()) continue;
                if (!r.matches("[0-9a-f]{64} [A-Za-z0-9_][A-Za-z0-9_./-]*") || r.contains("..")) {
                    throw new IOException("목록에 이상한 줄이 있음");
                }
                l.sha.put(r.substring(65), r.substring(0, 64));
            }
            if (!l.sha.containsKey("index.html")) throw new IOException("index.html이 없음");
            return l;
        }
    }

    private final Base base;
    private final File root;
    private final String url;
    private Listing own;
    private Listing active;
    private File dir;

    Updates(Base base, File root, String url) {
        this.base = base;
        this.root = root;
        this.url = url;
        start();
    }

    /** 이번에 쓸 파일을 정한다. 앱을 켤 때와 새 버전을 적용할 때 부른다. */
    synchronized void start() {
        active = null;
        dir = null;
        try (InputStream in = base.open(LIST)) {
            own = Listing.read(in);
        } catch (IOException e) {
            own = null;
            return;
        }
        Properties p = state();
        int v = number(p, "version");
        // 스토어에서 앱이 바뀌었으면 받아 둔 조각은 바탕이 달라져 쓸 수 없다
        if (v <= own.version || number(p, "base") != own.version) {
            if (v > 0) {
                p.remove("version");
                write(p);
            }
            clean(null);
            return;
        }
        File d = new File(root, String.valueOf(v));
        if (number(p, "tries") >= 2) {
            p.setProperty("bad", String.valueOf(v));
            p.remove("version");
            p.remove("tries");
            write(p);
            clean(null);
            return;
        }
        try (InputStream in = new FileInputStream(new File(d, LIST))) {
            active = Listing.read(in);
            dir = d;
            p.setProperty("tries", String.valueOf(number(p, "tries") + 1));
            write(p);
        } catch (IOException e) {
            p.remove("version");
            write(p);
            clean(null);
        }
    }

    /** 게임이 끝까지 잘 열렸다. */
    synchronized void healthy() {
        Properties p = state();
        if (p.remove("tries") != null) write(p);
    }

    synchronized int version() {
        return active != null ? active.version : own != null ? own.version : 0;
    }

    /** 게임 파일을 연다. 받아 둔 새 파일이 있으면 그것을, 없으면 앱에 든 것을 준다. */
    InputStream open(String path) throws IOException {
        File d;
        synchronized (this) {
            d = active != null && active.sha.containsKey(path) ? dir : null;
        }
        if (d != null) {
            File f = new File(d, path);
            if (f.isFile()) return new FileInputStream(f);
        }
        return base.open(path);
    }

    /** 새 버전이 있으면 받아 둔다. 다 받아 바로 쓸 수 있으면 true. 인터넷을 쓰므로 뒤쪽 스레드에서 부른다. */
    boolean fetch() throws IOException {
        Listing from;
        File was;
        Properties p;
        synchronized (this) {
            if (own == null) return false;
            from = active;
            was = dir;
            p = state();
        }
        Listing next = Listing.read(new ByteArrayInputStream(get(LIST + "?t=" + System.currentTimeMillis())));
        if (next.needs > NATIVE || next.version <= version() || next.version == number(p, "bad")) return false;
        if (next.version == number(p, "version")) return true;
        File tmp = new File(root, "new");
        wipe(tmp);
        for (Map.Entry<String, String> e : next.sha.entrySet()) {
            String path = e.getKey();
            String sha = e.getValue();
            if (sha.equals(own.sha.get(path))) continue;
            byte[] b = null;
            if (from != null && sha.equals(from.sha.get(path))) {
                File f = new File(was, path);
                if (f.isFile()) b = all(new FileInputStream(f));
            }
            if (b == null || !sha.equals(hash(b))) b = get(path + "?v=" + sha.substring(0, 12));
            if (!sha.equals(hash(b))) throw new IOException("받은 파일이 목록과 다름: " + path);
            put(new File(tmp, path), b);
        }
        StringBuilder s = new StringBuilder().append(next.version).append(' ').append(next.needs).append('\n');
        for (Map.Entry<String, String> e : next.sha.entrySet()) {
            s.append(e.getValue()).append(' ').append(e.getKey()).append('\n');
        }
        put(new File(tmp, LIST), s.toString().getBytes(StandardCharsets.UTF_8));
        synchronized (this) {
            File d = new File(root, String.valueOf(next.version));
            wipe(d);
            if (!tmp.renameTo(d)) throw new IOException("폴더 이름을 바꾸지 못함");
            p = state();
            p.setProperty("version", String.valueOf(next.version));
            p.setProperty("base", String.valueOf(own.version));
            p.remove("tries");
            write(p);
            clean(d);
        }
        return true;
    }

    private byte[] get(String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url + path).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setUseCaches(false);
        try {
            if (c.getResponseCode() != 200) throw new IOException("응답 " + c.getResponseCode());
            return all(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private static byte[] all(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            for (int n; (n = i.read(b)) > 0; ) {
                o.write(b, 0, n);
                if (o.size() > MAX) throw new IOException("파일이 너무 큼");
            }
            return o.toByteArray();
        }
    }

    private static String hash(byte[] b) throws IOException {
        try {
            StringBuilder s = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) {
                s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
            }
            return s.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static void put(File f, byte[] b) throws IOException {
        File d = f.getParentFile();
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("폴더를 만들지 못함");
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(b);
        }
    }

    private Properties state() {
        Properties p = new Properties();
        try (InputStream in = new FileInputStream(new File(root, "state"))) {
            p.load(in);
        } catch (IOException | IllegalArgumentException ignored) {
            // 처음이거나 깨졌으면 빈 상태로 시작한다
        }
        return p;
    }

    private void write(Properties p) {
        File tmp = new File(root, "state.tmp");
        try {
            root.mkdirs();
            try (OutputStream o = new FileOutputStream(tmp)) {
                p.store(o, null);
            }
            tmp.renameTo(new File(root, "state"));
        } catch (IOException ignored) {
            // 저장하지 못하면 다음에 다시 받는다
        }
    }

    private static int number(Properties p, String k) {
        try {
            return Integer.parseInt(p.getProperty(k, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 지금 쓰는 폴더와 keep만 남기고 지운다. */
    private void clean(File keep) {
        File[] l = root.listFiles(File::isDirectory);
        if (l == null) return;
        for (File f : l) {
            if (!f.equals(keep) && !f.equals(dir)) wipe(f);
        }
    }

    private static void wipe(File f) {
        File[] l = f.listFiles();
        if (l != null) for (File x : l) wipe(x);
        f.delete();
    }
}
