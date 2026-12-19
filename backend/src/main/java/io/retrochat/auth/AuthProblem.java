package io.retrochat.auth;

import org.springframework.http.HttpStatus;

class AuthProblem extends RuntimeException {
  private final HttpStatus status;
  private final String code;

  AuthProblem(HttpStatus status, String code, String message) {
    super(message);
    this.status = status;
    this.code = code;
  }

  HttpStatus status() {
    return status;
  }

  String code() {
    return code;
  }
}
