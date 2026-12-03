package com.platform.modules.sys.service;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;

/** 离线解析微信商户证书、配套私钥及平台公钥, 不保留上传文件路径. */
public final class PaymentKeyMaterial {
    /** 静态证书校验不可实例化. */
    private PaymentKeyMaterial() {}

    /** 校验证书有效期、序列号、RSA 位数与商户密钥配对. */
    public static boolean valid(Map<String, String> values) {
        try {
            var certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(values.get("certificate").getBytes(StandardCharsets.US_ASCII)));
            certificate.checkValidity();
            var merchantKey = privateKey(values.get("privateKey"));
            var platformKey = publicKey(values.get("publicKey"));
            return certificate.getPublicKey() instanceof RSAPublicKey merchantCertificate
                    && merchantKey.getModulus().bitLength() >= 2048
                    && platformKey.getModulus().bitLength() >= 2048
                    && merchantCertificate.getModulus().equals(merchantKey.getModulus())
                    && !platformKey.getModulus().equals(merchantKey.getModulus())
                    && certificate.getSerialNumber().toString(16).equalsIgnoreCase(
                            values.get("merchantSerialNumber").replaceFirst("^0+(?!$)", ""));
        } catch (GeneralSecurityException | IllegalArgumentException | NullPointerException error) {
            return false;
        }
    }

    /** 读取微信商户平台导出的 PKCS#8 PEM 私钥. */
    public static RSAPrivateKey privateKey(String value) throws GeneralSecurityException {
        return (RSAPrivateKey) KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(pem(value, "PRIVATE KEY")));
    }

    /** 读取微信平台发布的 X.509 公钥 PEM. */
    public static RSAPublicKey publicKey(String value) throws GeneralSecurityException {
        return (RSAPublicKey) KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(pem(value, "PUBLIC KEY")));
    }

    /** 不接受多对象文件、任意文件路径或随附内容. */
    private static byte[] pem(String value, String type) {
        String start = "-----BEGIN " + type + "-----";
        String end = "-----END " + type + "-----";
        if (!value.startsWith(start) || !value.endsWith(end)) throw new IllegalArgumentException();
        return Base64.getDecoder().decode(value.substring(start.length(), value.length() - end.length()).replaceAll("\\s", ""));
    }
}
