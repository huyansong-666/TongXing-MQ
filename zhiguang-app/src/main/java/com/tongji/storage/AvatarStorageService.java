package com.tongji.storage;

import com.tongji.common.exception.BusinessException;
import com.tongji.common.exception.ErrorCode;
import com.tongji.profile.api.dto.ProfileResponse;
import com.tongji.profile.service.ProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AvatarStorageService {
    private static final int MAX_UPLOAD_BYTES = 5 * 1024 * 1024;
    private static final int MAX_SOURCE_EDGE = 4096;
    private static final int AVATAR_EDGE = 256;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ProfileService profiles;
    private final OssStorageService oss;
    private volatile boolean tableReady;

    public ProfileResponse save(long userId, MultipartFile file) {
        byte[] png = toAvatarPng(file);
        if (oss.isConfigured()) {
            return profiles.updateAvatar(userId, oss.uploadAvatar(userId, png));
        }
        ensureTable();
        String url = "/api/v1/profile/avatar/" + userId + "?v=" + UUID.randomUUID();
        return transactions.execute(status -> {
            jdbc.update("""
                    INSERT INTO user_avatar(user_id, image_png) VALUES (?, ?)
                    ON DUPLICATE KEY UPDATE image_png = ?
                    """, userId, png, png);
            return profiles.updateAvatar(userId, url);
        });
    }

    public byte[] find(long userId) {
        ensureTable();
        return jdbc.query("SELECT image_png FROM user_avatar WHERE user_id = ?",
                result -> result.next() ? result.getBytes(1) : null, userId);
    }

    // Existing development volumes can pick up the avatar table without reinitialization.
    private synchronized void ensureTable() {
        if (tableReady) return;
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS user_avatar (
                    user_id BIGINT NOT NULL PRIMARY KEY,
                    image_png MEDIUMBLOB NOT NULL
                )
                """);
        tableReady = true;
    }

    private static byte[] toAvatarPng(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > MAX_UPLOAD_BYTES) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请选择不超过 5 MB 的图片");
        }
        try (var input = new MemoryCacheImageInputStream(file.getInputStream())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalidImage();
            var reader = readers.next();
            try {
                var format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("png") && !format.equals("jpeg") && !format.equals("gif")) {
                    throw invalidImage();
                }
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width > MAX_SOURCE_EDGE || height > MAX_SOURCE_EDGE || width < 1 || height < 1) {
                    throw new BusinessException(ErrorCode.BAD_REQUEST, "头像图片的宽和高均需在 4096 像素以内");
                }
                int square = Math.min(width, height);
                var parameters = reader.getDefaultReadParam();
                parameters.setSourceRegion(new java.awt.Rectangle((width - square) / 2, (height - square) / 2,
                        square, square));
                int sample = Math.max(1, square / AVATAR_EDGE);
                parameters.setSourceSubsampling(sample, sample, 0, 0);
                BufferedImage image = reader.read(0, parameters);
                int edge = Math.min(AVATAR_EDGE, square);
                var avatar = new BufferedImage(edge, edge, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = avatar.createGraphics();
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    graphics.drawImage(image, 0, 0, edge, edge, null);
                } finally {
                    graphics.dispose();
                }
                var data = new ByteArrayOutputStream();
                ImageIO.write(avatar, "png", data);
                return data.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException ex) {
            throw invalidImage();
        }
    }

    private static BusinessException invalidImage() {
        return new BusinessException(ErrorCode.BAD_REQUEST, "请上传有效的 JPG、PNG 或 GIF 图片");
    }
}
