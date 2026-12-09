package com.affytechnologies.faire.dataaccess.dto;

import org.springframework.http.HttpStatus;

public record ErrorMessageDto(String message, HttpStatus httpStatus) {}
