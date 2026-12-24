package org.studentdiscounts.antifraud.botscoring;

import java.util.Locale;

public enum SubjectType {
  USER("users"),
  VISITOR("visitors");

  private final String path;

  SubjectType(String path) {
    this.path = path;
  }

  public String key() {
    return name().toLowerCase(Locale.ROOT);
  }

  public static SubjectType fromPath(String path) {
    for (SubjectType type : values()) {
      if (type.path.equals(path)) return type;
    }
    throw new IllegalArgumentException(path);
  }
}
