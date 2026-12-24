package org.studentdiscounts.antifraud.security;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

public final class ReviewerPermissions {
  public static final String RISK_REVIEW = "RISK_REVIEW";
  private static final Set<String> REVIEWER_ROLES = Set.of("MODERATOR", "SENIOR_MODERATOR");

  private ReviewerPermissions() {}

  public static boolean grantsReview(Collection<String> roles) {
    return roles.stream().anyMatch(REVIEWER_ROLES::contains);
  }

  public static JwtAuthenticationConverter converter() {
    var converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(ReviewerPermissions::authorities);
    return converter;
  }

  private static Collection<GrantedAuthority> authorities(Jwt jwt) {
    List<String> roles = jwt.getClaimAsStringList("roles");
    return roles != null && grantsReview(roles)
        ? List.of(new SimpleGrantedAuthority(RISK_REVIEW))
        : List.of();
  }
}
