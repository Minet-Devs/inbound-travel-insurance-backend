package com.travel.insurance.cellulant;

import com.travel.insurance.config.CellulantProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Encrypts the checkout payload the way Tingg's reference implementation does: AES-CBC with the key taken
 * from the first 32 hex characters of SHA-256(secretKey) and the IV from the first 16 of SHA-256(ivKey),
 * with the ciphertext base64-encoded twice.
 */
@Component
@RequiredArgsConstructor
public class CellulantPayloadEncryptor {

    private final CellulantProperties properties;

    public String encrypt(String json) {
        try {
            SecretKeySpec key = new SecretKeySpec(
                    sha256Hex(properties.getSecretKey()).substring(0, 32).getBytes(StandardCharsets.UTF_8), "AES");
            IvParameterSpec iv = new IvParameterSpec(
                    sha256Hex(properties.getIvKey()).substring(0, 16).getBytes(StandardCharsets.UTF_8));
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, key, iv);
            byte[] encrypted = cipher.doFinal(json.getBytes(StandardCharsets.UTF_8));
            byte[] once = Base64.getEncoder().encode(encrypted);
            return Base64.getEncoder().encodeToString(once);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to encrypt the Cellulant checkout payload", e);
        }
    }

    private static String sha256Hex(String value) throws GeneralSecurityException {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
