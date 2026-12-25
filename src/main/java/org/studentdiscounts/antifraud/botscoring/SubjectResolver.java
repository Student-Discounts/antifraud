package org.studentdiscounts.antifraud.botscoring;

import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.studentdiscounts.antifraud.security.AccessTokenValidators;

public class SubjectResolver {
  private static final String BEARER = "Bearer ";
  private final ObjectProvider<JwtDecoder> decoder;

  public SubjectResolver(ObjectProvider<JwtDecoder> decoder) {
    this.decoder = decoder;
  }

  public Optional<UUID> userOf(String authorization) {
    if (authorization == null || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length()))
      return Optional.empty();
    JwtDecoder jwt = decoder.getIfAvailable();
    if (jwt == null) return Optional.empty();
    try {
      String subject = jwt.decode(authorization.substring(BEARER.length()).strip()).getSubject();
      return AccessTokenValidators.canonicalUuid(subject)
          ? Optional.of(UUID.fromString(subject))
          : Optional.empty();
    } catch (JwtException | IllegalArgumentException rejected) {
      return Optional.empty();
    }
  }
}
