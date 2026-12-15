package com.example.api_booking.controller;

import com.example.api_booking.common.api.ApiResponse;
import com.example.api_booking.dto.AmenityRequest;
import com.example.api_booking.dto.ServiceAdminRequest;
import com.example.api_booking.dto.SuggestionAdminRequest;
import com.example.api_booking.service.AccountAdminService;
import com.example.api_booking.service.CatalogExtrasService;
import com.example.api_booking.service.ImageUploadService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** ADMIN only: services, suggestions, amenities, room photos and receptionists' hotels. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminExtrasController {
  private static final Map<String, String> SORTS = Map.of("id", "id", "name", "name");

  private final CatalogExtrasService extras;
  private final AccountAdminService accounts;
  private final ImageUploadService uploads;

  public AdminExtrasController(
      CatalogExtrasService extras, AccountAdminService accounts, ImageUploadService uploads) {
    this.extras = extras;
    this.accounts = accounts;
    this.uploads = uploads;
  }

  private static ResponseEntity<?> created(String message, Object body) {
    return ResponseEntity.status(201).body(ApiResponse.success(message, body, 201));
  }

  @GetMapping("/services")
  public Object services(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "name,asc") String sort,
      @RequestParam(required = false) Long hotelId,
      @RequestParam(required = false) Boolean active) {
    return ApiResponse.ok(extras.services(AdminController.page(page, size, sort, SORTS), hotelId, active));
  }

  @PostMapping("/services")
  public ResponseEntity<?> createService(@Valid @RequestBody ServiceAdminRequest body) {
    return created("Đã tạo dịch vụ", extras.createService(body));
  }

  @PutMapping("/services/{id}")
  public Object updateService(@PathVariable long id, @Valid @RequestBody ServiceAdminRequest body) {
    return ApiResponse.success("Đã cập nhật dịch vụ", extras.updateService(id, body), 200);
  }

  @GetMapping("/suggestions")
  public Object suggestions(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "name,asc") String sort,
      @RequestParam(required = false) Long hotelId,
      @RequestParam(required = false) Boolean active) {
    return ApiResponse.ok(extras.suggestions(AdminController.page(page, size, sort, SORTS), hotelId, active));
  }

  @PostMapping("/suggestions")
  public ResponseEntity<?> createSuggestion(@Valid @RequestBody SuggestionAdminRequest body) {
    return created("Đã tạo gợi ý", extras.createSuggestion(body));
  }

  @PutMapping("/suggestions/{id}")
  public Object updateSuggestion(@PathVariable long id, @Valid @RequestBody SuggestionAdminRequest body) {
    return ApiResponse.success("Đã cập nhật gợi ý", extras.updateSuggestion(id, body), 200);
  }

  @GetMapping("/amenities")
  public Object amenities() {
    return ApiResponse.ok(extras.amenities());
  }

  @PostMapping("/amenities")
  public ResponseEntity<?> createAmenity(@Valid @RequestBody AmenityRequest body) {
    return created("Đã tạo tiện ích", extras.createAmenity(body));
  }

  @PutMapping("/amenities/{id}")
  public Object updateAmenity(@PathVariable long id, @Valid @RequestBody AmenityRequest body) {
    return ApiResponse.success("Đã cập nhật tiện ích", extras.updateAmenity(id, body), 200);
  }

  public record IdsRequest(@NotNull @Size(max = 200) List<@NotNull Long> ids) {}

  @GetMapping("/room-types/{id}/amenities")
  public Object typeAmenities(@PathVariable long id) {
    return ApiResponse.ok(extras.typeAmenities(id));
  }

  @PutMapping("/room-types/{id}/amenities")
  public Object setTypeAmenities(@PathVariable long id, @Valid @RequestBody IdsRequest body) {
    return ApiResponse.success("Đã cập nhật tiện ích của loại phòng", extras.setTypeAmenities(id, body.ids()), 200);
  }

  public record ImagesRequest(@NotNull @Size(max = 10) List<@NotNull String> urls) {}

  @GetMapping("/rooms/{id}/images")
  public Object images(@PathVariable long id) {
    return ApiResponse.ok(extras.images(id));
  }

  @PutMapping("/rooms/{id}/images")
  public Object setImages(@PathVariable long id, @Valid @RequestBody ImagesRequest body) {
    return ApiResponse.success("Đã cập nhật ảnh phòng", extras.setImages(id, body.urls()), 200);
  }

  public record UploadRequest(@NotNull ImageUploadService.Purpose purpose) {}

  /** Signed permission to send one photo to Cloudinary; the secret stays on the server. */
  @PostMapping("/images/upload-ticket")
  public Object uploadTicket(@Valid @RequestBody UploadRequest body) {
    return ApiResponse.ok(uploads.ticket(body.purpose()));
  }

  @GetMapping("/users/{id}/hotels")
  public Object hotels(@PathVariable long id) {
    return ApiResponse.ok(accounts.hotels(id));
  }

  @PutMapping("/users/{id}/hotels")
  public Object setHotels(@PathVariable long id, @Valid @RequestBody IdsRequest body) {
    return ApiResponse.success("Đã phân công khách sạn", accounts.setHotels(id, body.ids()), 200);
  }
}
