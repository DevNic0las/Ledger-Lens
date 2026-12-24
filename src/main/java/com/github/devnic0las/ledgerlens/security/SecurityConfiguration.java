package com.github.devnic0las.ledgerlens.security;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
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
@EnableConfigurationProperties({RateLimitProperties.class, CorsProperties.class})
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
                                          RateLimitFilter rateLimitFilter,
                                          Environment environment) throws Exception {
    boolean demo = demoMode(environment);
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
            .authorizeHttpRequests(auth -> {
              auth.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                      .requestMatchers("/actuator/health").permitAll()
                      .requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**", "/error").permitAll();
              if (demo) {
                // Somente o POST /imports fica público, e somente em modo demo.
                auth.requestMatchers(HttpMethod.POST, "/imports").permitAll();
              }
              auth.anyRequest().authenticated();
            })
            // Antes do filtro de autenticação: tentativa com senha errada também paga a cota.
            //
            // A ordem em relação ao CORS é o que importa aqui: o CorsFilter do Spring Security
            // fica no início da cadeia (antes do CsrfFilter), e ancorar o rate limit em
            // UsernamePasswordAuthenticationFilter coloca-o DEPOIS do CorsFilter. Assim um
            // 429 sai com Access-Control-Allow-Origin e o navegador entrega o 429 ao app, em
            // vez de mascará-lo como erro de rede. Ancorar em outro ponto (ex.: antes de
            // CorsFilter) reintroduziria esse bug — ver SecurityCorsTest.
            .addFilterBefore(rateLimitFilter, UsernamePasswordAuthenticationFilter.class);

    return http.build();
  }

  /** Modo demo por perfil {@code demo} ou pela propriedade {@code lens.demo.enabled=true}. */
  private static boolean demoMode(Environment environment) {
    return environment.acceptsProfiles(Profiles.of("demo"))
            || environment.getProperty("lens.demo.enabled", Boolean.class, false);
  }

  /**
   * CORS com origens explícitas, vindas de {@code ledgerlens.cors.allowed-origins}
   * ({@code LEDGERLENS_CORS_ALLOWED_ORIGINS}, separadas por vírgula).
   *
   * <p><b>Padrão vazio</b>: em produção nenhuma origem é liberada sem configuração explícita.
   * Nada de {@code "*"} — a API carrega credencial no header, e liberar qualquer origem
   * permitiria que um site alheio conduzisse chamadas autenticadas do visitante.
   *
   * <p><b>{@code allowCredentials} desligado</b>: Basic vai no header {@code Authorization},
   * não em cookie; liberar credenciais só ampliaria a superfície sem necessidade.
   *
   * <p><b>Cabeçalhos expostos</b>: sem {@code Expose-Headers} o JavaScript só lê os headers
   * "simples". O front precisa de {@code Retry-After} (para dizer quanto esperar no 429) e de
   * {@code X-RateLimit-Remaining} (para mostrar a cota restante).
   */
  @Bean
  CorsConfigurationSource corsConfigurationSource(CorsProperties properties) {
    var configuration = new CorsConfiguration();
    // setAllowedOrigins (lista explícita), não setAllowedOriginPatterns: padrão é comparar a
    // origem exata, e não há curinga nenhum.
    configuration.setAllowedOrigins(properties.allowedOrigins());
    configuration.setAllowedMethods(List.of("GET", "POST", "OPTIONS"));
    // Idempotency-Key é exigido pelo POST /transactions; sem ele no preflight o navegador
    // bloqueia a requisição real.
    configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key"));
    configuration.setExposedHeaders(List.of("Retry-After", "X-RateLimit-Remaining"));
    configuration.setAllowCredentials(false);
    configuration.setMaxAge(3600L);

    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", configuration);
    return source;
  }
}
