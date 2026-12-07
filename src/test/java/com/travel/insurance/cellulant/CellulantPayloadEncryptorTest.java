package com.travel.insurance.cellulant;

import com.travel.insurance.config.CellulantProperties;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

class CellulantPayloadEncryptorTest {

    private static final String SECRET = "secret-key";
    private static final String IV = "iv-key";

    private final CellulantProperties properties = new CellulantProperties();
    private final CellulantPayloadEncryptor encryptor = new CellulantPayloadEncryptor(properties);

    private static String sha256Hex(String value) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void producesDoubleBase64AesCbcCiphertextThatDecryptsBack() throws Exception {
        properties.setSecretKey(SECRET);
        properties.setIvKey(IV);
        String json = "{\"requestAmount\":\"100.00\",\"currencyCode\":\"KES\"}";

        String encrypted = encryptor.encrypt(json);

        byte[] cipherText = Base64.getDecoder().decode(Base64.getDecoder().decode(encrypted));
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE,
                new SecretKeySpec(sha256Hex(SECRET).substring(0, 32).getBytes(StandardCharsets.UTF_8), "AES"),
                new IvParameterSpec(sha256Hex(IV).substring(0, 16).getBytes(StandardCharsets.UTF_8)));
        assertThat(new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8)).isEqualTo(json);
    }

    @Test
    void sameInputGivesSameOutput() {
        properties.setSecretKey(SECRET);
        properties.setIvKey(IV);

        assertThat(encryptor.encrypt("{}")).isEqualTo(encryptor.encrypt("{}"));
    }
}
