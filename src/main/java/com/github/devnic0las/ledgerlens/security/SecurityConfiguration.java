package com.github.devnic0las.ledgerlens.security;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Segurança da demo: Basic auth stateless com um usuário em memória e rate limit por IP.
 *
 * <p><b>Por que Basic e não sessão:</b> a API é consumida por curl e pelo front, e Basic é o
 * mecanismo que não exige estado no servidor. {@code STATELESS} garante que nenhuma
 * {@code HttpSession} seja criada (e o {@code JSESSIONID} não vaze em log nem em cache).
 *
 * <p><b>CSRF desligado</b> porque não há cookie de sessão a proteger: sem sessão, um site
 * terceiro não consegue "carregar" a credencial do usuário automaticamente. Ligar CSRF aqui só
 * quebraria o {@code curl} sem ganhar proteção real.
 *
 * <p><b>Usuário único em memória</b> é decisão de escopo, não de produção: não há cadastro,
 * papéis nem persistência de usuário. O valor está registrado nas limitações do README.
 */
@Configuration
@EnableConfigurationProperties(RateLimitProperties.class)
class SecurityConfiguration {

  @Bean
  PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
  }

  /**
   * Um único usuário, com a senha codificada na subida. {@link DemoCredentials} lança se as
   * variáveis faltarem — falhar no boot é melhor que subir com credencial previsível.
   */
  @Bean
  UserDetailsService userDetailsService(DemoCredentials credentials, PasswordEncoder encoder) {
    var user = User.withUsername(credentials.username())
            .password(encoder.encode(credentials.password()))
            .roles("DEMO")
            .build();
    return new InMemoryUserDetailsManager(user);
  }

  @Bean
  SecurityFilterChain securityFilterChain(HttpSecurity http,
                                          ProblemDetailAuthenticationEntryPoint entryPoint,
                                          ProblemDetailAccessDeniedHandler accessDeniedHandler,
                                          RateLimitFilter rateLimitFilter) throws Exception {
    http
            // Sem sessão: cada requisição se autentica pelo header Authorization.
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // Sem cookie de sessão não há superfície de CSRF a proteger.
            .csrf(AbstractHttpConfigurer::disable)
            // Preflight não carrega Authorization; se exigir autenticação, o navegador nunca
            // chega a fazer a requisição real.
            .cors(Customizer.withDefaults())
            .httpBasic(basic -> basic.authenticationEntryPoint(entryPoint))
            .exceptionHandling(handling -> handling
                    .authenticationEntryPoint(entryPoint)
                    .accessDeniedHandler(accessDeniedHandler))
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                    .requestMatchers("/actuator/health").permitAll()
                    .requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                    .anyRequest().authenticated())
            // Antes do filtro de autenticação: tentativa com senha errada também paga a cota.
            .addFilterBefore(rateLimitFilter, UsernamePasswordAuthenticationFilter.class);

    return http.build();
  }

  /**
   * CORS para o front em desenvolvimento. O front usa o proxy do Vite, então em dev a chamada
   * é same-origin; esta configuração existe para permitir `Authorization` quando o bundle for
   * servido de outra origem. Não há {@code allowCredentials}: Basic vai no header, não em
   * cookie, então liberar credenciais só ampliaria a superfície.
   */
  @Bean
  CorsConfigurationSource corsConfigurationSource() {
    var configuration = new CorsConfiguration();
    configuration.setAllowedOriginPatterns(List.of("*"));
    configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key"));
    configuration.setMaxAge(3600L);

    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", configuration);
    return source;
  }
}
