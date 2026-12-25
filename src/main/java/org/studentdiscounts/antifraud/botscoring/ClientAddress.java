package org.studentdiscounts.antifraud.botscoring;

import jakarta.servlet.http.HttpServletRequest;
import java.math.BigInteger;
import java.net.InetAddress;
import java.util.List;

final class ClientAddress {
  static final String REAL_IP_HEADER = "X-Real-IP";
  private final List<Network> trustedProxies;

  ClientAddress(List<String> trustedProxies) {
    this.trustedProxies = trustedProxies.stream().map(Network::parse).toList();
  }

  String resolve(HttpServletRequest request) {
    InetAddress remote = literal(request.getRemoteAddr());
    if (remote == null) return "";
    if (trusted(remote)) {
      InetAddress forwarded = literal(request.getHeader(REAL_IP_HEADER));
      if (forwarded != null) return forwarded.getHostAddress();
    }
    return remote.getHostAddress();
  }

  boolean trusted(InetAddress address) {
    return trustedProxies.stream().anyMatch(network -> network.contains(address));
  }

  static InetAddress literal(String value) {
    if (value == null || value.isBlank() || value.length() > 64) return null;
    try {
      return InetAddress.ofLiteral(value.strip());
    } catch (IllegalArgumentException notLiteral) {
      return null;
    }
  }

  record Network(byte[] address, int prefix) {
    static Network parse(String cidr) {
      String[] parts = cidr.strip().split("/", 2);
      InetAddress address = literal(parts[0]);
      if (address == null) throw new IllegalArgumentException("Invalid trusted proxy: " + cidr);
      int bits = address.getAddress().length * 8;
      int prefix = parts.length == 2 ? Integer.parseInt(parts[1]) : bits;
      if (prefix < 0 || prefix > bits) {
        throw new IllegalArgumentException("Invalid trusted proxy prefix: " + cidr);
      }
      return new Network(address.getAddress(), prefix);
    }

    boolean contains(InetAddress candidate) {
      byte[] other = candidate.getAddress();
      if (other.length != address.length) return false;
      int bits = address.length * 8;
      BigInteger mask =
          BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE).shiftRight(prefix).not();
      return new BigInteger(1, address).and(mask).equals(new BigInteger(1, other).and(mask));
    }
  }
}
