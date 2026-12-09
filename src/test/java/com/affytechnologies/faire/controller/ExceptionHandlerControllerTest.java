package com.affytechnologies.faire.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.affytechnologies.faire.dataaccess.dto.ErrorMessageDto;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class ExceptionHandlerControllerTest {

  private final ExceptionHandlerController controller = new ExceptionHandlerController();

  @Test
  void mapsBusinessExceptionToConfiguredHttpResponse() {
    BusinessException exception =
        new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "Task could not be processed.");

    ResponseEntity<ErrorMessageDto> response =
        controller.handleBusinessException(exception);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(response.getBody())
        .isEqualTo(
            new ErrorMessageDto(
                "Task could not be processed.", HttpStatus.UNPROCESSABLE_ENTITY));
  }
}
