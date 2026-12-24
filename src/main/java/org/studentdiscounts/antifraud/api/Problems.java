package org.studentdiscounts.antifraud.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import tools.jackson.databind.ObjectMapper;

public final class Problems {
  public static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

  private Problems() {}

  public static Map<String, Object> body(int status, String code, String instance) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("type", "about:blank");
    body.put("title", titleOf(status));
    body.put("status", status);
    body.put("code", code);
    body.put("instance", instance);
    return body;
  }

  public static void write(
      ObjectMapper json,
      HttpServletRequest request,
      HttpServletResponse response,
      int status,
      String code)
      throws IOException {
    response.setStatus(status);
    response.setContentType(PROBLEM_JSON.toString());
    json.writeValue(response.getOutputStream(), body(status, code, request.getRequestURI()));
  }

  private static String titleOf(int status) {
    HttpStatus resolved = HttpStatus.resolve(status);
    return resolved == null ? "Error" : resolved.getReasonPhrase();
  }
}
