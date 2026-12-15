package com.example.api_booking.service;

import static com.example.api_booking.service.Fixtures.refused;
import static com.example.api_booking.service.Fixtures.user;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.api_booking.dto.AmenityRequest;
import com.example.api_booking.dto.ServiceAdminRequest;
import com.example.api_booking.dto.SuggestionAdminRequest;
import com.example.api_booking.repository.CatalogAdminRepository;
import com.example.api_booking.repository.CatalogExtrasRepository;
import com.example.api_booking.repository.UserRepository;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CatalogExtrasServiceTest {
  @Mock CatalogExtrasRepository extras;
  @Mock CatalogAdminRepository catalog;
  @Mock UserService users;
  @Mock UserRepository userRows;
  @InjectMocks CatalogExtrasService service;

  @BeforeEach
  void signedInAsAdmin() {
    lenient().when(users.require("ADMIN")).thenReturn(user(1, "ADMIN"));
    lenient().when(catalog.room(eq(7L), any())).thenReturn(Optional.of(mock(CatalogAdminRepository.AdminRoom.class)));
    lenient().when(catalog.roomType(3)).thenReturn(Optional.of(mock(CatalogAdminRepository.RoomType.class)));
  }

  private static ServiceAdminRequest breakfast(long hotel) {
    return new ServiceAdminRequest(hotel, "Bữa sáng", null, new BigDecimal("150000"), "người", null, true);
  }

  private static CatalogExtrasRepository.Service saved(long hotel) {
    return new CatalogExtrasRepository.Service(
        4, hotel, "An Hòa", "Bữa sáng", null, new BigDecimal("150000"), "người", null, true);
  }

  @Test
  void createService_unknownHotel_isRefused() {
    when(catalog.hotel(10)).thenReturn(Optional.empty());
    refused(400, "INVALID_REQUEST", () -> service.createService(breakfast(10)));
    verify(extras, never()).createService(any());
  }

  @Test
  void updateService_otherHotel_isRefused() {
    when(extras.service(4)).thenReturn(Optional.of(saved(10)));
    refused(400, "INVALID_REQUEST", () -> service.updateService(4, breakfast(11)));
    verify(extras, never()).updateService(anyLong(), any());
  }

  @Test
  void updateService_sameHotel_isSavedAndAudited() {
    when(extras.service(4)).thenReturn(Optional.of(saved(10)));
    service.updateService(4, breakfast(10));
    verify(extras).updateService(4, breakfast(10));
    verify(userRows).audit(1, "SERVICE_UPDATED", 4);
  }

  @Test
  void createSuggestion_onlyLatitude_isRefused() {
    when(catalog.hotel(10)).thenReturn(Optional.of(mock(CatalogAdminRepository.Hotel.class)));
    var request =
        new SuggestionAdminRequest(10L, "Hồ Gươm", "Tham quan", null, null, BigDecimal.ONE, null, null, true);
    refused(400, "INVALID_REQUEST", () -> service.createSuggestion(request));
    verify(extras, never()).createSuggestion(any());
  }

  @Test
  void updateSuggestionAndAmenity_unknownId_areNotFound() {
    when(extras.suggestion(9)).thenReturn(Optional.empty());
    when(extras.amenity(9)).thenReturn(Optional.empty());
    refused(
        404,
        "SUGGESTION_NOT_FOUND",
        () ->
            service.updateSuggestion(
                9, new SuggestionAdminRequest(10L, "Hồ Gươm", "Tham quan", null, null, null, null, null, true)));
    refused(404, "AMENITY_NOT_FOUND", () -> service.updateAmenity(9, new AmenityRequest("Wi-Fi", null, true)));
  }

  @Test
  void setTypeAmenities_repeatedIds_areSavedOnce() {
    when(extras.existingAmenities(Set.of(1L, 2L))).thenReturn(2L);
    service.setTypeAmenities(3, List.of(1L, 2L, 1L));
    verify(extras).replaceTypeAmenities(3, Set.of(1L, 2L));
  }

  @Test
  void setTypeAmenities_unknownOrTooMany_areRefused() {
    when(extras.existingAmenities(Set.of(1L, 99L))).thenReturn(1L);
    refused(400, "INVALID_REQUEST", () -> service.setTypeAmenities(3, List.of(1L, 99L)));
    refused(
        400,
        "INVALID_REQUEST",
        () -> service.setTypeAmenities(3, LongStream.rangeClosed(1, 51).boxed().toList()));
    verify(extras, never()).replaceTypeAmenities(anyLong(), any());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "http://a.test/1.jpg", "javascript:alert(1)", "https://a.test/a b.jpg"})
  void setImages_notAnHttpsLink_isRefused(String url) {
    refused(400, "INVALID_REQUEST", () -> service.setImages(7, List.of(url)));
    verify(extras, never()).replaceImages(anyLong(), any());
  }

  @Test
  void setImages_atMostTenOfFiveHundredCharacters() {
    String longest = "https://a.test/" + "x".repeat(485);
    var ten = Collections.nCopies(10, longest);
    service.setImages(7, ten);
    verify(extras).replaceImages(7, ten);
    refused(400, "INVALID_REQUEST", () -> service.setImages(7, Collections.nCopies(11, "https://a.test/1.jpg")));
    refused(400, "INVALID_REQUEST", () -> service.setImages(7, List.of(longest + "x")));
  }

  @Test
  void images_unknownRoom_isNotFound() {
    when(catalog.room(eq(8L), any())).thenReturn(Optional.empty());
    refused(404, "ROOM_NOT_FOUND", () -> service.images(8));
  }
}
