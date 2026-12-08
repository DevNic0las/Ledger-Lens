package com.github.devnic0las.ledgerlens.security;

import com.github.devnic0las.ledgerlens.api.ErrorCode;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * {@code 401} em {@code application/problem+json}, no mesmo formato dos demais erros.
 *
 * <p>Sem isto, o Spring Security responde {@code 401} com corpo vazio e o cliente da API
 * (inclusive o front) receberia um "erro" que não é {@code ProblemDetail}: o contrato de erro
 * passaria a ter duas formas, uma para erro de negócio e outra para erro de autenticação.
 *
 * <p><b>Não envia {@code WWW-Authenticate}.</b> Esse header existe para ativar o popup nativo
 * do navegador, e é exatamente isso que quebra um cliente JavaScript: ao ver o header num
 * {@code fetch}, o Chrome intercepta a resposta e o app nunca recebe o {@code 401} — login e
 * sessão expirada deixam de ser tratáveis. A credencial vai no header {@code Authorization},
 * então o {@code WWW-Authenticate} não acrescenta nada ao contrato.
 *
 * <p>Nunca diz se o usuário existe — só "credencial ausente ou inválida" — para não diferenciar
 * username errado de senha errada.
 */
@Component
class ProblemDetailAuthenticationEntryPoint implements AuthenticationEntryPoint {

  private final ObjectMapper objectMapper;

  ProblemDetailAuthenticationEntryPoint(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  @Override
  public void commence(HttpServletRequest request, HttpServletResponse response,
                       AuthenticationException authException) throws IOException {
    var problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED,
            "Authentication is required to access this resource");
    problem.setTitle("Unauthorized");
    // Mesmo formato de erro do resto da API: o front decide por `code`, nunca por texto.
    problem.setProperty("code", ErrorCode.UNAUTHORIZED.code());
    problem.setProperty("message", "Authentication is required to access this resource");

    response.setStatus(HttpStatus.UNAUTHORIZED.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    objectMapper.writeValue(response.getOutputStream(), problem);
  }
}
