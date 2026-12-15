package com.example.api_booking.common.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.api_booking.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PageQueryTest {
  @ParameterizedTest
  @CsvSource({"0, 1, 0", "0, 100, 0", "3, 20, 60"})
  void of_validPage_computesTheOffset(int page, int size, int offset) {
    assertThat(PageQuery.of(page, size, "name,asc", "id", "name").offset()).isEqualTo(offset);
  }

  @ParameterizedTest
  @CsvSource({"-1, 20", "0, 0", "0, 101", "2147483647, 100"})
  void of_pageOutOfRange_isRefused(int page, int size) {
    assertThatThrownBy(() -> PageQuery.of(page, size, "id,asc", "id")).isInstanceOf(BusinessException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "name", "name,up", "password_hash,asc", "id;drop table rooms,asc", "name,asc,id"})
  void of_sortOutsideTheList_isRefused(String sort) {
    assertThatThrownBy(() -> PageQuery.of(0, 20, sort, "id", "name")).isInstanceOf(BusinessException.class);
  }

  @Test
  void of_equalValues_areOrderedById() {
    assertThat(PageQuery.of(0, 20, "name,desc", "id", "name").order()).isEqualTo("name desc, id asc");
    assertThat(PageQuery.of(0, 20, "id,desc", "id", "name").order()).isEqualTo("id desc");
  }
}
