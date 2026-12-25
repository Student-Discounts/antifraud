package org.studentdiscounts.antifraud.botscoring;

public record IpWindow(
    long count,
    long distinctVisitors,
    long automationCount,
    long decoyCount,
    long headerConsistencySum) {
  public static final IpWindow EMPTY = new IpWindow(0, 0, 0, 0, 0);
}
