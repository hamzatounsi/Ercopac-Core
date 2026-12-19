package com.ercopac.ercopac_tracker.fourd.service;

import com.ercopac.ercopac_tracker.fourd.config.FourDPlanningProperties;
import com.ercopac.ercopac_tracker.fourd.domain.CadFileFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

/**
 * Stores uploaded CAD files below the dedicated CAD storage root
 * ({organisationId}/{projectId}/{uuid}.stp|.glb). Stored names are generated on the server; the
 * client file name is kept only as metadata.
 */
@Component
public class CadFileStorage {

    /** Bytes inspected to recognise the file content. */
    private static final int SNIFF_BYTES = 64;

    private final FourDPlanningProperties properties;

    public CadFileStorage(FourDPlanningProperties properties) {
        this.properties = properties;
    }

    public record StoredFile(String relativePath, long size, String sha256) {
    }

    public StoredFile store(MultipartFile file, CadFileFormat format, Long organisationId, Long projectId) {
        Path root = properties.getStorageRoot();
        String relative = organisationId + "/" + projectId + "/" + UUID.randomUUID() + format.storageExtension();
        Path target = resolve(relative);
        Path temp = null;
        try {
            Files.createDirectories(target.getParent());
            temp = Files.createTempFile(target.getParent(), "upload-", ".part");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long size = 0;
            byte[] head = new byte[SNIFF_BYTES];
            int headLength = 0;
            try (InputStream in = new DigestInputStream(file.getInputStream(), digest);
                 OutputStream out = Files.newOutputStream(temp)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    if (headLength < SNIFF_BYTES) {
                        int copy = Math.min(read, SNIFF_BYTES - headLength);
                        System.arraycopy(buffer, 0, head, headLength, copy);
                        headLength += copy;
                    }
                    size += read;
                    if (size > properties.getMaxUploadBytes()) {
                        throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                                "The CAD file exceeds the maximum size of "
                                        + properties.getMaxUploadBytes() / (1024 * 1024) + " MB.");
                    }
                    out.write(buffer, 0, read);
                }
            }
            if (size == 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The CAD file is empty.");
            requireContentMatches(format, head, headLength);
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            temp = null;
            if (!target.startsWith(root)) throw new IllegalStateException("CAD storage path escaped its root.");
            return new StoredFile(relative, size, HexFormat.of().formatHex(digest.digest()));
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store the CAD file.");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // a leftover .part file is harmless and never served
                }
            }
        }
    }

    /** Absolute path of a stored file, refusing anything outside the storage root. */
    public Path resolve(String relativePath) {
        Path root = properties.getStorageRoot();
        Path path = root.resolve(relativePath).normalize();
        if (!path.startsWith(root) || path.equals(root)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid CAD storage path.");
        }
        return path;
    }

    public void delete(String relativePath) {
        try {
            Files.deleteIfExists(resolve(relativePath));
        } catch (IOException ignored) {
            // the metadata is removed regardless; an orphan file is cleaned up by the operator
        }
    }

    /** STEP files start with the ISO-10303-21 header, GLB files with the binary glTF 2 magic. */
    static void requireContentMatches(CadFileFormat format, byte[] head, int length) {
        boolean ok;
        if (format == CadFileFormat.GLB) {
            ok = length >= 8 && head[0] == 'g' && head[1] == 'l' && head[2] == 'T' && head[3] == 'F'
                    && head[4] == 2 && head[5] == 0 && head[6] == 0 && head[7] == 0;
        } else {
            int start = 0;
            if (length >= 3 && (head[0] & 0xFF) == 0xEF && (head[1] & 0xFF) == 0xBB && (head[2] & 0xFF) == 0xBF) start = 3;
            while (start < length && Character.isWhitespace(head[start])) start++;
            String text = new String(head, start, Math.max(0, length - start), StandardCharsets.US_ASCII)
                    .toUpperCase(Locale.ROOT);
            ok = text.startsWith("ISO-10303-21");
        }
        if (!ok) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    format == CadFileFormat.GLB
                            ? "The file is not a binary glTF 2.0 (.glb) model."
                            : "The file is not a STEP (ISO 10303-21) model.");
        }
    }
}
