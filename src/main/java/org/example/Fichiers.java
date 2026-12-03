package org.example;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;

public class Fichiers {

    public static final long TAILLE_MAX = 25L * 1024 * 1024;   // 25 Mo
    private static final Path DOSSIER = Path.of("fichiers");
    private static final SecureRandom ALEA = new SecureRandom();

    // Fichiers exécutables refusés
    private static final Set<String> INTERDITES = Set.of(
            "exe", "bat", "cmd", "com", "scr", "msi", "ps1", "vbs", "vbe",
            "js", "jse", "jar", "sh", "dll", "lnk", "reg", "hta", "cpl");

    public record Stocke(String nomStockage, long taille) {}

    public record Fichier(long id, long salonId, String nomOriginal, String nomStockage, long taille) {}

    // Le nom envoyé par l'utilisateur n'est qu'une étiquette : on enlève chemins et caractères de contrôle
    public static String nettoyerNom(String brut) {
        if (brut == null) {
            return "fichier";
        }
        String nom = brut.replace('\\', '/');
        nom = nom.substring(nom.lastIndexOf('/') + 1);
        nom = nom.replaceAll("\\p{Cntrl}", "").strip();
        if (nom.length() > 150) {
            nom = nom.substring(nom.length() - 150);   // on garde la fin, donc l'extension
        }
        return nom.isEmpty() ? "fichier" : nom;
    }

    public static boolean extensionInterdite(String nom) {
        int point = nom.lastIndexOf('.');
        return point >= 0 && INTERDITES.contains(nom.substring(point + 1).toLowerCase(Locale.ROOT));
    }

    // Écrit le fichier sur le disque sous un nom aléatoire.
    // Renvoie null (et ne garde rien) si le fichier dépasse la taille maximale.
    public static Stocke stocker(InputStream flux) throws IOException {
        Files.createDirectories(DOSSIER);
        byte[] octets = new byte[16];
        ALEA.nextBytes(octets);
        String nom = HexFormat.of().formatHex(octets);
        Path cible = DOSSIER.resolve(nom);

        long total = 0;
        boolean tropGros = false;
        try (OutputStream sortie = Files.newOutputStream(cible, StandardOpenOption.CREATE_NEW)) {
            byte[] tampon = new byte[8192];
            int lu;
            while ((lu = flux.read(tampon)) != -1) {
                total += lu;
                if (total > TAILLE_MAX) {
                    tropGros = true;
                    break;
                }
                sortie.write(tampon, 0, lu);
            }
        } catch (IOException e) {
            Files.deleteIfExists(cible);
            throw e;
        }
        if (tropGros) {
            Files.deleteIfExists(cible);
            return null;
        }
        return new Stocke(nom, total);
    }

    // Chemin sur le disque, ou null si le nom n'a pas la forme attendue (protection contre « ../ »)
    public static Path chemin(String nomStockage) {
        if (nomStockage == null || !nomStockage.matches("[0-9a-f]{32}")) {
            return null;
        }
        return DOSSIER.resolve(nomStockage);
    }

    public static void supprimer(String nomStockage) {
        try {
            Path p = chemin(nomStockage);
            if (p != null) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public static Fichier trouver(long id) throws SQLException {
        String sql = """
            SELECT f.id, m.salon_id, f.nom_original, f.nom_stockage, f.taille
            FROM fichiers f
            JOIN messages m ON m.id = f.message_id
            WHERE f.id = ?""";
        try (Connection c = BaseDeDonnees.connecter();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new Fichier(rs.getLong("id"), rs.getLong("salon_id"),
                        rs.getString("nom_original"), rs.getString("nom_stockage"),
                        rs.getLong("taille"));
            }
        }
    }
}