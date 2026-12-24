package dev.dsmnh.horizon.chat.skin.internal;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * SkinCache 磁盘存储：records 保存身份解析状态，blobs 保存按 PNG 内容寻址的不可变图片。
 * 所有方法均应在工作线程调用；构造时创建目录，因此只在客户端启用皮肤服务后创建。
 */
public final class SkinCacheStore {

    private static final Logger LOG = LogManager.getLogger("HorizonChat");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int RECORD_LIMIT = 262144;

    private final File root;
    private final File recordsDir;
    private final File blobsDir;
    private final File tmpDir;

    public SkinCacheStore(File root) {
        this.root = root;
        this.recordsDir = new File(root, "records");
        this.blobsDir = new File(root, "blobs");
        this.tmpDir = new File(root, "tmp");
        ensureDir(root);
        ensureDir(recordsDir);
        ensureDir(blobsDir);
        ensureDir(tmpDir);
        cleanTmp();
    }

    private static void ensureDir(File dir) {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            LOG.warn("[SkinCache] 无法创建缓存目录: " + dir);
        }
    }

    public File root() {
        return root;
    }

    public CacheRecord readRecord(String lookupKey) {
        File file = recordPath(lookupKey);
        if (!file.isFile()) return null;
        try {
            byte[] bytes = readFileLimited(file, RECORD_LIMIT);
            CacheRecord record = GSON.fromJson(new String(bytes, StandardCharsets.UTF_8), CacheRecord.class);
            if (record == null || record.schema != 1) return null;
            if (record.attempts == null) record.attempts = new LinkedHashMap<String, Attempt>();
            if (record.validators == null) record.validators = new LinkedHashMap<String, Validator>();
            return record;
        } catch (Throwable t) {
            LOG.warn("[SkinCache] 忽略无法解析的缓存记录: " + file.getName());
            return null;
        }
    }

    public void writeRecord(String lookupKey, CacheRecord record) {
        record.schema = 1;
        record.lookupKey = lookupKey;
        try {
            byte[] bytes = GSON.toJson(record).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > RECORD_LIMIT) throw new IOException("record exceeds limit");
            atomicWrite(recordPath(lookupKey), bytes);
        } catch (Throwable t) {
            LOG.warn("[SkinCache] 写入缓存记录失败: " + lookupKey, t);
        }
    }

    public void deleteRecord(String lookupKey) {
        File file = recordPath(lookupKey);
        if (file.isFile() && !file.delete()) LOG.warn("[SkinCache] 无法删除缓存记录: " + file.getName());
    }

    public byte[] readBlob(String hash) {
        if (!isSha256(hash)) return null;
        File file = blobPath(hash);
        if (!file.isFile()) return null;
        try {
            byte[] bytes = readFileLimited(file, 8 * 1024 * 1024);
            if (!sha256(bytes).equalsIgnoreCase(hash) || !validPng(bytes)) {
                LOG.warn("[SkinCache] 缓存图片校验失败，已忽略: " + hash);
                file.delete();
                return null;
            }
            return bytes;
        } catch (Throwable t) {
            LOG.warn("[SkinCache] 读取缓存图片失败: " + hash);
            return null;
        }
    }

    public void writeBlob(String hash, byte[] bytes) {
        if (!isSha256(hash) || bytes == null || !validPng(bytes)) return;
        File file = blobPath(hash);
        if (file.isFile() && file.length() == bytes.length && readBlob(hash) != null) return;
        try {
            atomicWrite(file, bytes);
        } catch (Throwable t) {
            LOG.warn("[SkinCache] 写入缓存图片失败: " + hash, t);
        }
    }

    public void cleanTmp() {
        File[] files = tmpDir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isFile()) file.delete();
        }
    }

    /** 超出容量时删除最旧记录，并删除不再被任何剩余记录引用的图片。 */
    public void pruneIfNeeded(long maxBytes) {
        if (maxBytes <= 0 || totalBytes() <= maxBytes) return;
        File[] records = recordsDir.listFiles();
        if (records != null) {
            List<File> list = new ArrayList<File>();
            for (File file : records) if (file.isFile() && file.getName().endsWith(".json")) list.add(file);
            Collections.sort(list, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return Long.compare(a.lastModified(), b.lastModified());
                }
            });
            for (File file : list) {
                if (totalBytes() <= maxBytes) break;
                file.delete();
            }
        }
        if (totalBytes() <= maxBytes) {
            pruneOrphanBlobs();
        }
    }

    private void pruneOrphanBlobs() {
        Set<String> referenced = new HashSet<String>();
        File[] records = recordsDir.listFiles();
        if (records != null) {
            for (File file : records) {
                if (!file.isFile() || !file.getName().endsWith(".json")) continue;
                try {
                    CacheRecord record = GSON.fromJson(
                        new String(readFileLimited(file, RECORD_LIMIT), StandardCharsets.UTF_8), CacheRecord.class);
                    if (record != null && record.active != null) {
                        addBlob(referenced, record.active.skin);
                        addBlob(referenced, record.active.cape);
                        addBlob(referenced, record.active.elytra);
                    }
                } catch (Throwable ignored) {}
            }
        }
        File[] blobs = blobsDir.listFiles();
        if (blobs == null) return;
        for (File file : blobs) {
            if (!file.isFile()) continue;
            String name = file.getName();
            String hash = name.endsWith(".png") ? name.substring(0, name.length() - 4) : name;
            if (!referenced.contains(hash)) file.delete();
        }
    }

    private static void addBlob(Set<String> set, CachedTexture texture) {
        if (texture != null && texture.blob != null) set.add(texture.blob);
    }

    public long totalBytes() {
        long total = 0;
        total += directoryBytes(recordsDir);
        total += directoryBytes(blobsDir);
        return total;
    }

    private static long directoryBytes(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        long total = 0L;
        for (File file : files) if (file.isFile()) total += file.length();
        return total;
    }

    private File recordPath(String lookupKey) {
        return new File(recordsDir, sha256(lookupKey) + ".json");
    }

    private File blobPath(String hash) {
        return new File(blobsDir, hash + ".png");
    }

    private void atomicWrite(File target, byte[] bytes) throws IOException {
        ensureDir(tmpDir);
        File tmp = File.createTempFile("skin-", ".tmp", tmpDir);
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            out.write(bytes);
            out.flush();
            out.getFD().sync();
        } finally {
            if (out != null) out.close();
        }
        try {
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            if (!tmp.renameTo(target)) {
                tmp.delete();
                throw e;
            }
            tmp.delete();
        }
    }

    private static byte[] readFileLimited(File file, int limit) throws IOException {
        long length = file.length();
        if (length > limit) throw new IOException("file exceeds limit");
        InputStream in = new FileInputStream(file);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.max(0, length));
            byte[] buffer = new byte[4096];
            int n;
            int total = 0;
            while ((n = in.read(buffer)) >= 0) {
                total += n;
                if (total > limit) throw new IOException("file exceeds limit");
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    public static String sha256(String value) {
        return sha256(value.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256(byte[] value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) sb.append(String.format("%02x", Integer.valueOf(b & 0xff)));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean isSha256(String value) {
        if (value == null || value.length() != 64) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F')) return false;
        }
        return true;
    }

    /** 校验 PNG 签名与 64×64/64×32 尺寸。 */
    public static boolean validPng(byte[] bytes) {
        if (bytes == null || bytes.length < 24) return false;
        byte[] signature = { (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a };
        for (int i = 0; i < signature.length; i++) if (bytes[i] != signature[i]) return false;
        if (bytes[12] != 'I' || bytes[13] != 'H' || bytes[14] != 'D' || bytes[15] != 'R') return false;
        int width = readInt(bytes, 16);
        int height = readInt(bytes, 20);
        // 支持原版 64×32/64×64，以及 LittleSkin 常见的等比高清皮肤（如 128×128、1024×512）。
        if (width < 64 || height < 32 || width > 4096 || height > 4096 || width % 64 != 0) return false;
        return height == width || height == width / 2;
    }

    private static int readInt(byte[] bytes, int offset) {
        return (bytes[offset] & 0xff) << 24 | (bytes[offset + 1] & 0xff) << 16 | (bytes[offset + 2] & 0xff) << 8
            | bytes[offset + 3] & 0xff;
    }

    public static final class CacheRecord {
        public int schema = 1;
        public String lookupKey;
        public Identity identity = new Identity();
        public Active active;
        public Map<String, Attempt> attempts = new LinkedHashMap<String, Attempt>();
        public Map<String, Validator> validators = new LinkedHashMap<String, Validator>();
        public long nameToUuidValidUntil;
        public long updatedAt;
    }

    public static final class Identity {
        public String uuid;
        public String name;
    }

    public static final class Active {
        public String sourceId;
        public long expiresAt;
        public CachedTexture skin;
        public CachedTexture cape;
        public CachedTexture elytra;
    }

    public static final class CachedTexture {
        public String url;
        public String blob;
        public String model;
    }

    public static final class Attempt {
        public String state;
        public long checkedAt;
        public long validUntil;
        public long nextRetryAt;
        public int failures;
    }

    public static final class Validator {
        public String etag;
        public String lastModified;
    }
}
