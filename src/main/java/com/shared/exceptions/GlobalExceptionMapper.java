package com.shared.exceptions;

import com.shared.dto.ApiResponse;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import java.sql.SQLException;

@Provider
public class GlobalExceptionMapper implements ExceptionMapper<Exception> {

  private static final org.jboss.logging.Logger LOG =
      org.jboss.logging.Logger.getLogger(GlobalExceptionMapper.class);

  @Override
  public Response toResponse(Exception exception) {

    if (exception instanceof ConflictException) {
      return ApiResponse.error(null, exception.getMessage(), Response.Status.CONFLICT);
    }
    if (exception instanceof UnauthorizedException) {
      return ApiResponse.error(null, exception.getMessage(), Response.Status.UNAUTHORIZED);
    }
    if (exception instanceof ResourceNotFoundException) {
      return ApiResponse.error(null, exception.getMessage(), Response.Status.NOT_FOUND);
    }

    if (exception instanceof ValidationException) {
      return ApiResponse.error(null, exception.getMessage(), Response.Status.BAD_REQUEST);
    }

    if (exception instanceof SQLException) {
      return ApiResponse.error(null, exception.getMessage(), Response.Status.BAD_REQUEST);
    }

    LOG.error("Unhandled exception", exception);
    String detail = exception.getMessage();
    return ApiResponse.error(
        null,
        detail == null || detail.isBlank() ? "An unexpected error occurred" : detail,
        Response.Status.BAD_REQUEST);
  }
}
