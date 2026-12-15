package com.example.api_booking.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Cloudinary account, from environment variables only. Photo upload stays off until all three
 * values are set; pasting https:// links keeps working either way.
 */
@Component
public class CloudinarySettings {
  private final String cloudName;
  private final String apiKey;
  private final String apiSecret;
  private final String folder;

  public CloudinarySettings(
      @Value("${app.cloudinary.cloud-name:}") String cloudName,
      @Value("${app.cloudinary.api-key:}") String apiKey,
      @Value("${app.cloudinary.api-secret:}") String apiSecret,
      @Value("${app.cloudinary.folder:stayly}") String folder) {
    this.cloudName = cloudName.strip();
    this.apiKey = apiKey.strip();
    this.apiSecret = apiSecret.strip();
    this.folder = folder.strip();
  }

  public boolean ready() {
    return cloudName.matches("[A-Za-z0-9_-]+")
        && apiKey.matches("[0-9]+")
        && !apiSecret.isEmpty()
        && folder.matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*");
  }

  public String cloudName() {
    return cloudName;
  }

  public String apiKey() {
    return apiKey;
  }

  String apiSecret() {
    return apiSecret;
  }

  public String folder() {
    return folder;
  }
}
