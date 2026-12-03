package org.example;

import at.favre.lib.crypto.bcrypt.BCrypt;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;

public class Securite {

    private static final SecureRandom ALEA = new SecureRandom();

    // Sans 0/O ni 1/I/L : on évite les confusions quand quelqu'un recopie un code
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    // --- Mots de passe : BCrypt ---

    public static String hasherMotDePasse(String motDePasse) {
        return BCrypt.withDefaults().hashToString(12, motDePasse.toCharArray());
    }

    public static boolean verifierMotDePasse(String motDePasse, String hash) {
        return BCrypt.verifyer().verify(motDePasse.toCharArray(), hash).verified;
    }

    // --- Codes d'accès : aléatoire + SHA-256 ---

    // Génère un code du type K7Q4-92XM-TD5B
    public static String genererCode() {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            if (i > 0 && i % 4 == 0) {
                code.append('-');
            }
            code.append(ALPHABET.charAt(ALEA.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }
    // Mot de passe aléatoire de 16 caractères, sans caractères ambigus
    public static String genererMotDePasse() {
        StringBuilder motDePasse = new StringBuilder();
        for (int i = 0; i < 16; i++) {
            motDePasse.append(ALPHABET.charAt(ALEA.nextInt(ALPHABET.length())));
        }
        return motDePasse.toString();
    }

    // Empreinte d'un code (tirets, espaces et casse ignorés)
    public static String hacherCode(String code) {
        try {
            String propre = code.replaceAll("[\\s-]", "").toUpperCase();
            byte[] empreinte = MessageDigest.getInstance("SHA-256")
                    .digest(propre.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(empreinte);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}