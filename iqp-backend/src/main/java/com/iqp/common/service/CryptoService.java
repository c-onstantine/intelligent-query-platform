package com.iqp.common.service;

import com.iqp.common.config.IqpProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-GCM 加密（数据源密码等敏感信息存储）。
 * 密钥从环境变量 IQP_AES_KEY 注入（32 字节 Base64）。
 */
@Service
@RequiredArgsConstructor
public class CryptoService {

    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;

    private final IqpProperties properties;
    private final SecureRandom random = new SecureRandom();

    private SecretKey key() {
        String aesKey = properties.getSecurity().getAesKey();
        if (aesKey == null || aesKey.isBlank()) {
            throw new IllegalStateException("未配置加密密钥 IQP_AES_KEY");
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(aesKey);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("IQP_AES_KEY 不是合法的 Base64 编码", e);
        }
        if (raw.length != 16 && raw.length != 24 && raw.length != 32) {
            throw new IllegalStateException("IQP_AES_KEY 解码后长度为 " + raw.length
                    + " 字节，AES 密钥仅支持 16/24/32 字节");
        }
        return new SecretKeySpec(raw, "AES");
    }

    public String encrypt(String plaintext) {
        try {
            byte[] iv = new byte[IV_LEN];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[IV_LEN + encrypted.length];
            System.arraycopy(iv, 0, out, 0, IV_LEN);
            System.arraycopy(encrypted, 0, out, IV_LEN, encrypted.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("加密失败", e);
        }
    }

    public String decrypt(String ciphertext) {
        try {
            byte[] input = Base64.getDecoder().decode(ciphertext);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, input, 0, IV_LEN));
            byte[] plain = cipher.doFinal(input, IV_LEN, input.length - IV_LEN);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("解密失败", e);
        }
    }
}
