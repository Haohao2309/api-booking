package com.example.api_booking.service;

import com.example.api_booking.common.exception.BusinessException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Lets an ADMIN's browser send one photo straight to Cloudinary. The server only signs the upload:
 * the API secret never leaves it, and the signed fields fix where the photo goes, its formats and
 * its size, so the browser cannot change them. A signature is valid for one hour (Cloudinary rule).
 */
@Service
public class ImageUploadService {
  static final long MAX_BYTES = 10L * 1024 * 1024;

  /** What the photo is for; each has its own folder. */
  public enum Purpose {
    ROOM("rooms"),
    SERVICE("services"),
    SUGGESTION("suggestions");

    private final String folder;

    Purpose(String folder) {
      this.folder = folder;
    }
  }

  /** POST `fields` plus `file` to `uploadUrl` as multipart/form-data. */
  public record UploadTicket(String uploadUrl, Map<String, String> fields, long maxBytes) {}

  private final CloudinarySettings cloudinary;
  private final UserService users;

  public ImageUploadService(CloudinarySettings cloudinary, UserService users) {
    this.cloudinary = cloudinary;
    this.users = users;
  }

  public UploadTicket ticket(Purpose purpose) {
    users.require("ADMIN");
    if (!cloudinary.ready())
      throw new BusinessException(
          503,
          "IMAGE_UPLOAD_UNAVAILABLE",
          "Chưa cấu hình Cloudinary nên chưa tải ảnh lên được. Bạn vẫn có thể dán đường dẫn https://");
    var fields = new TreeMap<String, String>();
    fields.put("allowed_formats", "jpg,png,webp");
    // Folder shown in the Cloudinary console; the path in public_id only shapes the URL there.
    String folder = cloudinary.folder() + "/" + purpose.folder;
    fields.put("asset_folder", folder);
    // A new random name each time: an upload can never replace an existing photo.
    fields.put("public_id", folder + "/" + UUID.randomUUID());
    fields.put("timestamp", String.valueOf(Instant.now().getEpochSecond()));
    // Phone photos are scaled down before they are stored.
    fields.put("transformation", "c_limit,h_1600,w_1600,q_auto");
    fields.put("signature", sign(fields, cloudinary.apiSecret()));
    fields.put("api_key", cloudinary.apiKey());
    return new UploadTicket(
        "https://api.cloudinary.com/v1_1/" + cloudinary.cloudName() + "/image/upload", fields, MAX_BYTES);
  }

  /** Cloudinary rule: name=value pairs sorted by name, joined with &, then the secret; SHA-256 hex. */
  static String sign(Map<String, String> fields, String secret) {
    String text =
        new TreeMap<>(fields)
            .entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining("&"));
    try {
      var digest = MessageDigest.getInstance("SHA-256").digest((text + secret).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
