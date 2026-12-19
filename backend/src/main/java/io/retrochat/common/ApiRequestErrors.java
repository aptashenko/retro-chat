package io.retrochat.common;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiRequestErrors {
  @ExceptionHandler(ApiProblem.class)
  ResponseEntity<ApiError> apiProblem(ApiProblem problem) {
    return ResponseEntity.status(problem.status())
        .body(new ApiError(problem.status().value(), problem.code(), problem.getMessage()));
  }

  @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class})
  ResponseEntity<ApiError> invalidRequest() {
    return ResponseEntity.badRequest()
        .body(new ApiError(400, "INVALID_REQUEST", "Invalid request body."));
  }

  @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
  ResponseEntity<ApiError> unsupportedMediaType() {
    return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
        .body(new ApiError(415, "UNSUPPORTED_MEDIA_TYPE", "Use an application/json body."));
  }
}
