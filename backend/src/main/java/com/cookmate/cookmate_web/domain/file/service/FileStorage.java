package com.cookmate.cookmate_web.domain.file.service;

import com.cookmate.cookmate_web.domain.global.error.CustomException;
import com.cookmate.cookmate_web.domain.global.error.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.WRITE;

/**
 * @file        FileStorage.java
 * @description 업로드 경로, 이미지 형식 및 디스크 파일 관리
 * @author      강보람
 * @since       2026-11-23
 * @version     1.0
 */
@Slf4j
@Component
class FileStorage {

    private final Path root;

    FileStorage(@Value("${file.upload-dir}") String uploadDir) {
        root = Path.of(uploadDir).toAbsolutePath().normalize();
    }

    String originalName(String name) {
        if (name == null || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new CustomException(ErrorCode.FILE_INVALID_TYPE);
        }
        String normalized = name.replace('\\', '/');
        String leaf = normalized.substring(normalized.lastIndexOf('/') + 1);
        if (leaf.isBlank() || leaf.codePointCount(0, leaf.length()) > 255) {
            throw new CustomException(ErrorCode.FILE_INVALID_TYPE);
        }
        return leaf;
    }

    String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    String verifyImage(InputStream input, String extension) throws IOException {
        String format = switch (extension.toLowerCase(Locale.ROOT)) {
            case "jpg", "jpeg" -> "jpeg";
            case "png" -> "png";
            case "gif" -> "gif";
            default -> throw new CustomException(ErrorCode.FILE_INVALID_TYPE);
        };

        try (var image = new MemoryCacheImageInputStream(input)) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(image);
            if (!readers.hasNext()) throw new CustomException(ErrorCode.FILE_INVALID_TYPE);
            ImageReader reader = readers.next();
            try {
                reader.setInput(image, true, true);
                if (!format.equalsIgnoreCase(reader.getFormatName())
                        || reader.getWidth(0) < 1 || reader.getHeight(0) < 1) {
                    throw new CustomException(ErrorCode.FILE_INVALID_TYPE);
                }
            } catch (IOException e) {
                throw new CustomException(ErrorCode.FILE_INVALID_TYPE);
            } finally {
                reader.dispose();
            }
        }
        return "image/" + format;
    }

    Path write(String folder, String extension, byte[] bytes, List<Path> pendingFiles) throws IOException {
        Path target = directory(folder, true).resolve(UUID.randomUUID() + "." + extension);
        try (OutputStream stream = Files.newOutputStream(target, CREATE_NEW, WRITE, NOFOLLOW_LINKS)) {
            pendingFiles.add(target);
            stream.write(bytes);
        }
        return target;
    }

    Path read(String folder, String savedName) throws IOException {
        Path file = relativePath(savedName);
        if (file.getNameCount() != 1) throw new IOException("Invalid stored filename");
        Path target = directory(folder, false).resolve(file);
        if (!Files.isRegularFile(target, NOFOLLOW_LINKS) || !target.equals(target.toRealPath())) {
            throw new IOException("Stored file is unavailable");
        }
        return target;
    }

    void rollback(List<Path> pendingFiles) {
        for (Path path : pendingFiles) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                log.warn("업로드 롤백 파일 정리 실패. 저장 파일명: {}", path.getFileName());
            }
        }
    }

    private Path directory(String folder, boolean create) throws IOException {
        Path relative = relativePath(folder);
        if (create) Files.createDirectories(root);
        Path part = root.toRealPath();
        for (Path segment : relative) {
            part = part.resolve(segment);
            if (create && !Files.exists(part, NOFOLLOW_LINKS)) Files.createDirectories(part);
            if (!Files.isDirectory(part, NOFOLLOW_LINKS) || !part.equals(part.toRealPath())) {
                throw new IOException("Invalid upload directory");
            }
        }
        return part;
    }

    private Path relativePath(String path) throws IOException {
        if (path == null) throw new IOException("Missing upload path");
        String normalized = path.replace('\\', '/');
        for (String part : normalized.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.contains(":")) {
                throw new IOException("Invalid upload path segment");
            }
        }
        try {
            Path relative = Path.of(normalized);
            if (relative.isAbsolute()) throw new IOException("Absolute upload path");
            return relative;
        } catch (InvalidPathException e) {
            throw new IOException("Invalid upload path");
        }
    }
}
