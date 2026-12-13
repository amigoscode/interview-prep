package com.amigoscode.virtualthreads.cpu;

import com.amigoscode.virtualthreads.threads.InFlightRequests;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * CPU-bound work: hash a value over and over. No waiting at all, the thread computes the whole
 * time. Used by ./demo --scenario cpu to show what virtual threads do NOT speed up. Nothing to
 * change here.
 */
@RestController
public class CpuController {

    private final InFlightRequests inFlight;

    public CpuController(InFlightRequests inFlight) {
        this.inFlight = inFlight;
    }

    @GetMapping("/api/cpu")
    public Map<String, Object> hash(@RequestParam(defaultValue = "100000") int rounds) {
        try (InFlightRequests.Ticket ignored = inFlight.enter()) {
            byte[] value = "fare".getBytes(StandardCharsets.UTF_8);
            MessageDigest sha256 = sha256();
            for (int i = 0; i < rounds; i++) {
                value = sha256.digest(value);
            }
            Thread thread = Thread.currentThread();
            return Map.of("rounds", rounds, "hash", HexFormat.of().formatHex(value),
                    "servedBy", thread.getName(), "virtual", thread.isVirtual());
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
