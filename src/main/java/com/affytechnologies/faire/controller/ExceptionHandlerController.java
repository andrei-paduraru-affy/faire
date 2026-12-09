package com.affytechnologies.faire.controller;

import com.affytechnologies.faire.dataaccess.dto.ErrorMessageDto;
import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice
public class ExceptionHandlerController {

  @ExceptionHandler(BusinessException.class)
  public ResponseEntity<ErrorMessageDto> handleBusinessException(BusinessException exception) {
    log.error(exception.getMessage());
    return ResponseEntity.status(exception.getHttpStatus())
        .body(new ErrorMessageDto(exception.getMessage(), exception.getHttpStatus()));
  }
}
