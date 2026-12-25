package org.studentdiscounts.antifraud.botscoring;

public record TransportSignals(
    String ipHash,
    String userAgentFamily,
    boolean knownAutomation,
    boolean headless,
    int headerConsistency) {}
