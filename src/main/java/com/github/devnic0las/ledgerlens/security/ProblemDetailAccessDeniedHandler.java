package com.github.devnic0las.ledgerlens.security;

import com.github.devnic0las.ledgerlens.api.ErrorCode;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * {@code 403} em {@code application/problem+json}. Hoje não existe papel nem regra que negue
 * acesso a um usuário autenticado, mas o handler fica aqui para que a borda não caia no
 * formato legado se uma autorização por papel entrar depois.
 */
@Component
class ProblemDetailAccessDeniedHandler implements AccessDeniedHandler {

  private final ObjectMapper objectMapper;

  ProblemDetailAccessDeniedHandler(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  @Override
  public void handle(HttpServletRequest request, HttpServletResponse response,
                     AccessDeniedException accessDeniedException) throws IOException {
    var problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
            "You do not have permission to access this resource");
    problem.setTitle("Forbidden");
    problem.setProperty("code", ErrorCode.FORBIDDEN.code());
    problem.setProperty("message", "You do not have permission to access this resource");

    response.setStatus(HttpStatus.FORBIDDEN.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    objectMapper.writeValue(response.getOutputStream(), problem);
  }
}
