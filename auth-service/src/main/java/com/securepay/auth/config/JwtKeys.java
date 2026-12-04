package com.securepay.auth.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** RS256 signing key. Only the public half is ever published (JWKS); other services verify, never sign. */
@Component
public class JwtKeys {
    private static final Logger log = LoggerFactory.getLogger(JwtKeys.class);

    private final RSAKey rsaKey;

    public JwtKeys(AuthProperties props) throws Exception {
        String priv = props.keys().privateKeyPem();
        String pub = props.keys().publicKeyPem();
        RSAPrivateKey privateKey;
        RSAPublicKey publicKey;
        if (priv != null && !priv.isBlank() && pub != null && !pub.isBlank()) {
            KeyFactory kf = KeyFactory.getInstance("RSA");
            privateKey = (RSAPrivateKey) kf.generatePrivate(new PKCS8EncodedKeySpec(decode(priv)));
            publicKey = (RSAPublicKey) kf.generatePublic(new X509EncodedKeySpec(decode(pub)));
        } else {
            log.warn("No JWT key pair configured (auth.keys.*): generated an EPHEMERAL key; tokens become invalid on restart. "
                    + "Configure AUTH_JWT_PRIVATE_KEY / AUTH_JWT_PUBLIC_KEY for anything beyond local development.");
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            KeyPair pair = gen.generateKeyPair();
            privateKey = (RSAPrivateKey) pair.getPrivate();
            publicKey = (RSAPublicKey) pair.getPublic();
        }
        RSAKey unnamed = new RSAKey.Builder(publicKey).privateKey(privateKey).build();
        this.rsaKey = new RSAKey.Builder(publicKey).privateKey(privateKey).keyID(unnamed.computeThumbprint().toString()).build();
    }

    private static byte[] decode(String pem) {
        return Base64.getMimeDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", ""));
    }

    public RSAKey rsaKey() {
        return rsaKey;
    }

    public RSAPublicKey publicKey() throws Exception {
        return rsaKey.toRSAPublicKey();
    }

    public String publicJwks() {
        return new JWKSet(rsaKey.toPublicJWK()).toString();
    }
}
