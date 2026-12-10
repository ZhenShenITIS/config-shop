package tg.configshop.storage;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tg.configshop.model.SupportMessage;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

@Component
@Slf4j
public class SupportPhotoStorage {
    public static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final long MAX_PIXELS = 16_000_000;
    private final Path directory;

    public SupportPhotoStorage(@Value("${support.photos.directory:data/support-photos}") String directory) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
    }

    public SupportMessage.Photo save(byte[] bytes) {
        String mediaType = imageType(bytes);
        UUID id = UUID.randomUUID();
        try {
            Files.createDirectories(directory);
            try (var file = Files.newOutputStream(path(id), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                file.write(bytes);
            } catch (IOException failure) {
                if (!(failure instanceof java.nio.file.FileAlreadyExistsException)) discard(id);
                throw failure;
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not save support photo", failure);
        }
        return new SupportMessage.Photo(id, mediaType);
    }

    public byte[] read(UUID id) {
        try {
            return Files.readAllBytes(path(id));
        } catch (NoSuchFileException missing) {
            return null;
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not read support photo", failure);
        }
    }

    public void discard(UUID id) {
        try {
            Files.deleteIfExists(path(id));
        } catch (IOException failure) {
            log.warn("Could not remove support photo {}", id, failure);
        }
    }

    private Path path(UUID id) {
        return directory.resolve(id.toString());
    }

    private static String imageType(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw new InvalidPhotoException();
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new InvalidPhotoException();
            var reader = readers.next();
            try {
                String mediaType = switch (reader.getFormatName()) {
                    case "JPEG" -> "image/jpeg";
                    case "png" -> "image/png";
                    default -> throw new InvalidPhotoException();
                };
                reader.setInput(stream);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS) throw new InvalidPhotoException();
                reader.read(0).flush();
                return mediaType;
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException malformed) {
            throw new InvalidPhotoException();
        }
    }

    public static class InvalidPhotoException extends RuntimeException { }
}
