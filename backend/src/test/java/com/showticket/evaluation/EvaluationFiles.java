package com.showticket.evaluation;

import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

class EvaluationFiles {

    static byte[] read(String name) throws IOException {
        return new ClassPathResource("evaluation/" + name).getContentAsByteArray();
    }

    static String fingerprint(byte[] content, String... settings) throws NoSuchAlgorithmException {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        hash.update(content);
        hash.update(String.join("\n", settings).getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(hash.digest(), 0, 6);
    }
}
