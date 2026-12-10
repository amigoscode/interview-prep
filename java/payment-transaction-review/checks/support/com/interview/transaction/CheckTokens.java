package com.interview.transaction;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Mints HS256 tokens the way scripts/mint-token.py does, with the secret in application.properties. */
public final class CheckTokens {

  public static final String SECRET = "transaction-service-jwt-signing-secret-2026";

  private CheckTokens() {
  }

  public static String token(String merchantId, String... scopes) {
    return sign("{\"iss\":\"practice-idp\",\"sub\":\"" + merchantId + "-api\",\"merchant_id\":\"" + merchantId
        + "\",\"scope\":\"" + String.join(" ", scopes) + "\"}", SECRET);
  }

  public static String sign(String claimsJson, String secret) {
    Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
    String header = b64.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    String claims = b64.encodeToString(claimsJson.getBytes(StandardCharsets.UTF_8));
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      byte[] signature = mac.doFinal((header + "." + claims).getBytes(StandardCharsets.UTF_8));
      return header + "." + claims + "." + b64.encodeToString(signature);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
