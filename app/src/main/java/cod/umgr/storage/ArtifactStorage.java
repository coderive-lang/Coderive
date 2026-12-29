package cod.umgr.storage;

import java.io.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Low-level storage for artifacts in ZIP containers.
 * Handles reading/writing bytes to containers.
 * No caching, no serialization logic - just file I/O.
 *
 * PERFORMANCE: {@link #writeEntries(String, Map)} is the primary API.
 * It performs exactly ONE container read and ONE container write,
 * regardless of how many entries are written. Use {@link #writeEntry}
 * only for single-entry updates outside a batch.
 *
 * Java 7 compatible.
 */
public final class ArtifactStorage {
    
    private static final int BUFFER_SIZE = 8192;
    private static final int MAX_ENTRIES = 10000;
    
    private final String projectRoot;
    private final Map<String, Object> containerLocks;
    
    public ArtifactStorage(String projectRoot) {
        if (projectRoot == null) {
            throw new IllegalArgumentException("Project root cannot be null");
        }
        this.projectRoot = projectRoot;
        this.containerLocks = new LinkedHashMap<String, Object>();
    }
    
    private Object getLock(String containerName) {
        String key = projectRoot + "/src/bin/" + containerName;
        synchronized (containerLocks) {
            Object lock = containerLocks.get(key);
            if (lock == null) {
                lock = new Object();
                containerLocks.put(key, lock);
            }
            return lock;
        }
    }
    
    private File getContainerFile(String containerName) {
        return new File(projectRoot + "/src/bin/" + containerName);
    }
    
    private void ensureBinDirectory() {
        File binDir = new File(projectRoot + "/src/bin");
        if (!binDir.exists()) {
            binDir.mkdirs();
        }
    }
    
    public byte[] readEntry(String containerName, String entryName) throws IOException {
        File container = getContainerFile(containerName);
        Object lock = getLock(containerName);
        
        synchronized (lock) {
            if (!container.exists() || !container.isFile()) {
                return null;
            }
            
            ZipInputStream zis = null;
            try {
                zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(container)));
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    if (entry.isDirectory()) continue;
                    if (entryName.equals(entry.getName())) {
                        return readAllBytes(zis);
                    }
                }
                return null;
            } finally {
                if (zis != null) {
                    try { zis.close(); } catch (IOException ignored) {}
                }
            }
        }
    }
    
    /**
     * Single-entry write. Convenience wrapper around {@link #writeEntries}.
     * Prefer {@link #writeEntries} when writing more than one entry — it does
     * one container read/write for the entire batch instead of N.
     */
    public void writeEntry(String containerName, String entryName, byte[] data) 
            throws IOException {
        Map<String, byte[]> single = new LinkedHashMap<String, byte[]>(1);
        single.put(entryName, data);
        writeEntries(containerName, single);
    }
    
    /**
     * Batch write. Reads the container exactly once, merges all supplied
     * entries in memory, and rewrites it exactly once. This is O(N + M)
     * where N = existing entries and M = entries being written, instead
     * of O(N × M) from calling {@link #writeEntry} M times.
     */
    public void writeEntries(String containerName, Map<String, byte[]> newEntries) 
            throws IOException {
        if (newEntries == null || newEntries.isEmpty()) {
            return;
        }
        
        ensureBinDirectory();
        File container = getContainerFile(containerName);
        Object lock = getLock(containerName);
        
        synchronized (lock) {
            Map<String, byte[]> entries = readAllEntries(containerName);
            
            for (Map.Entry<String, byte[]> e : newEntries.entrySet()) {
                if (e.getKey() == null) {
                    throw new IOException("Entry name cannot be null");
                }
                if (e.getValue() == null) {
                    throw new IOException("Entry data cannot be null: " + e.getKey());
                }
                entries.put(e.getKey(), e.getValue());
            }
            
            if (entries.size() > MAX_ENTRIES) {
                throw new IOException("Too many entries in container: " + entries.size());
            }
            
            writeContainer(container, entries);
        }
    }
    
    /**
     * Batch delete. One container read, one container write.
     */
    public int deleteEntries(String containerName, java.util.Set<String> entryNames) 
            throws IOException {
        if (entryNames == null || entryNames.isEmpty()) {
            return 0;
        }
        
        File container = getContainerFile(containerName);
        Object lock = getLock(containerName);
        
        synchronized (lock) {
            Map<String, byte[]> entries = readAllEntries(containerName);
            int removed = 0;
            for (String name : entryNames) {
                if (entries.remove(name) != null) {
                    removed++;
                }
            }
            
            if (removed == 0) {
                return 0;
            }
            
            writeContainer(container, entries);
            return removed;
        }
    }
    
    public boolean deleteEntry(String containerName, String entryName) throws IOException {
        java.util.Set<String> one = new java.util.HashSet<String>(1);
        one.add(entryName);
        return deleteEntries(containerName, one) > 0;
    }
    
    /**
     * Single shared writer used by both writeEntries and deleteEntries.
     * Assumes caller holds the container lock and has already loaded/mutated entries.
     */
    private void writeContainer(File container, Map<String, byte[]> entries) 
            throws IOException {
        File temp = new File(container.getAbsolutePath() + ".tmp");
        ZipOutputStream zos = null;
        boolean moved = false;
        
        try {
            zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(temp)));
            zos.setLevel(ZipOutputStream.STORED);
            
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                byte[] value = e.getValue();
                CRC32 crc = new CRC32();
                crc.update(value);
                
                ZipEntry zipEntry = new ZipEntry(e.getKey());
                zipEntry.setMethod(ZipEntry.STORED);
                zipEntry.setSize(value.length);
                zipEntry.setCompressedSize(value.length);
                zipEntry.setCrc(crc.getValue());
                zos.putNextEntry(zipEntry);
                zos.write(value);
                zos.closeEntry();
            }
            
            zos.finish();
            zos.close();
            zos = null;
            
            if (container.exists() && !container.delete()) {
                // Ignore
            }
            if (!temp.renameTo(container)) {
                throw new IOException("Failed to rename temp file to container");
            }
            moved = true;
        } finally {
            if (zos != null) {
                try { zos.close(); } catch (IOException ignored) {}
            }
            if (!moved && temp.exists()) {
                temp.delete();
            }
        }
    }
    
    public Map<String, byte[]> readAllEntries(String containerName) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        File container = getContainerFile(containerName);
        
        if (!container.exists() || !container.isFile()) {
            return entries;
        }
        
        ZipInputStream zis = null;
        try {
            zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(container)));
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                entries.put(entry.getName(), readAllBytes(zis));
                if (entries.size() > MAX_ENTRIES) {
                    throw new IOException("Too many entries in container: " + entries.size());
                }
            }
        } finally {
            if (zis != null) {
                try { zis.close(); } catch (IOException ignored) {}
            }
        }
        return entries;
    }
    
    public boolean containerExists(String containerName) {
        File container = getContainerFile(containerName);
        return container.exists() && container.isFile();
    }
    
    public long getContainerModifiedTime(String containerName) {
        File container = getContainerFile(containerName);
        return container.exists() ? container.lastModified() : 0;
    }
    
    private byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[BUFFER_SIZE];
        int read;
        while ((read = in.read(buffer)) >= 0) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }
}