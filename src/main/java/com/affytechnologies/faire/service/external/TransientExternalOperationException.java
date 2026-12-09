package com.affytechnologies.faire.service.external;

import com.affytechnologies.faire.dataaccess.exception.BusinessException;
import org.springframework.http.HttpStatus;

public class TransientExternalOperationException extends BusinessException {

  public TransientExternalOperationException(String message, Throwable cause) {
    super(HttpStatus.SERVICE_UNAVAILABLE, message, cause);
  }

  public TransientExternalOperationException(String message) {
    super(HttpStatus.SERVICE_UNAVAILABLE, message);
  }
}
