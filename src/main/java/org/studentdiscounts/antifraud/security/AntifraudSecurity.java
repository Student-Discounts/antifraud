package org.studentdiscounts.antifraud.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.studentdiscounts.antifraud.api.Problems;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class AntifraudSecurity {
  public static final String MODERATION_PATHS = "/api/v1/antifraud/moderation/**";

  @Bean
  @Order(1)
  SecurityFilterChain moderationChain(HttpSecurity http, ObjectMapper json) throws Exception {
    AuthenticationEntryPoint unauthorized =
        (request, response, failure) -> {
          response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
          Problems.write(json, request, response, 401, "UNAUTHORIZED");
        };
    AccessDeniedHandler forbidden =
        (request, response, failure) -> Problems.write(json, request, response, 403, "FORBIDDEN");
    return stateless(http.securityMatcher(MODERATION_PATHS))
        .authorizeHttpRequests(
            access -> access.anyRequest().hasAuthority(ReviewerPermissions.RISK_REVIEW))
        .exceptionHandling(
            errors -> errors.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
        .oauth2ResourceServer(resource ->
            resource
                .jwt(jwt -> jwt.jwtAuthenticationConverter(ReviewerPermissions.converter()))
                .authenticationEntryPoint(unauthorized)
                .accessDeniedHandler(forbidden)
                .withObjectPostProcessor(
                    new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                      @Override
                      public <O extends BearerTokenAuthenticationFilter> O postProcess(O filter) {
                        filter.setAuthenticationFailureHandler((request, response, failure) -> {
                          if (failure instanceof AuthenticationServiceException) {
                            Problems.write(json, request, response, 503, "DEPENDENCY_UNAVAILABLE");
                          } else {
                            unauthorized.commence(request, response, failure);
                          }
                        });
                        return filter;
                      }
                    }))
        .build();
  }

  @Bean
  @Order(2)
  SecurityFilterChain openChain(HttpSecurity http) throws Exception {
    return stateless(http).authorizeHttpRequests(access -> access.anyRequest().permitAll()).build();
  }

  @Bean
  RequestRejectedHandler malformedRequests(ObjectMapper json) {
    return (request, response, rejected) ->
        Problems.write(json, request, response, 400, "MALFORMED_REQUEST");
  }

  private static HttpSecurity stateless(HttpSecurity http) throws Exception {
    return http.csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .requestCache(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable);
  }
}
