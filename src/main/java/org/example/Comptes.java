package org.example;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class Comptes {

    public record Resultat(boolean ok, String message) {}

    public record Utilisateur(long id, String nomComplet, String identifiant,
                              String fonction, int niveau, String service) {}

    private static final String CODE_INVALIDE = "Code invalide ou déjà utilisé.";

    // Empreinte factice : occupe le même temps de calcul quand l'identifiant n'existe pas
    private static final String FAUX_HASH = Securite.hasherMotDePasse("mot-de-passe-factice");

    private static final String SELECT_UTILISATEUR = """
        SELECT u.id, u.nom_complet, u.nom_utilisateur, u.mot_de_passe_hash,
               f.nom AS fonction, f.niveau AS niveau, s.nom AS service
        FROM utilisateurs u
        JOIN fonctions f ON f.id = u.fonction_id
        JOIN services  s ON s.id = u.service_id
        """;

    // Crée un code pour une fonction et un service.
    // Renvoie le code EN CLAIR : à remettre à la personne, il ne sera plus jamais visible.
    public static String creerCode(String nomFonction, String nomService) throws SQLException {
        String code = Securite.genererCode();
        String sql = """
            INSERT INTO codes_acces (code_hash, fonction_id, service_id)
            VALUES (?, (SELECT id FROM fonctions WHERE nom = ?),
                       (SELECT id FROM services  WHERE nom = ?))""";
        try (Connection c = BaseDeDonnees.connecter();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, Securite.hacherCode(code));
            ps.setString(2, nomFonction);
            ps.setString(3, nomService);
            ps.executeUpdate();
        }
        return code;
    }

    public static Resultat inscrire(String code, String nomComplet,
                                    String identifiant, String motDePasse) throws SQLException {

        // 1. Vérifications simples, sans toucher à la base
        if (code == null || nomComplet == null || identifiant == null || motDePasse == null
                || code.isBlank() || nomComplet.isBlank() || identifiant.isBlank() || motDePasse.isEmpty()) {
            return new Resultat(false, "Tous les champs sont obligatoires.");
        }
        String id = identifiant.trim().toLowerCase();   // identifiants insensibles à la casse
        if (!id.matches("[a-z0-9._-]{3,30}")) {
            return new Resultat(false, "Identifiant : 3 à 30 caractères (lettres, chiffres, point, tiret).");
        }
        if (motDePasse.length() < 8) {
            return new Resultat(false, "Le mot de passe doit contenir au moins 8 caractères.");
        }
        if (motDePasse.getBytes(StandardCharsets.UTF_8).length > 72) {
            return new Resultat(false, "Le mot de passe est trop long.");
        }

        // BCrypt est lent (volontairement) : on le calcule avant d'ouvrir la transaction
        String hash = Securite.hasherMotDePasse(motDePasse);
        String codeHash = Securite.hacherCode(code);

        try (Connection c = BaseDeDonnees.connecter()) {
            c.setAutoCommit(false);   // début de la transaction
            try {
                // 2. Le code existe-t-il et est-il libre ?
                long codeId, fonctionId, serviceId;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT id, fonction_id, service_id FROM codes_acces WHERE code_hash = ? AND utilise = 0")) {
                    ps.setString(1, codeHash);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            return new Resultat(false, CODE_INVALIDE);
                        }
                        codeId = rs.getLong("id");
                        fonctionId = rs.getLong("fonction_id");
                        serviceId = rs.getLong("service_id");
                    }
                }

                // 3. L'identifiant est-il déjà pris ?
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT 1 FROM utilisateurs WHERE nom_utilisateur = ?")) {
                    ps.setString(1, id);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            return new Resultat(false, "Cet identifiant est déjà utilisé.");
                        }
                    }
                }

                // 4. Marquer le code comme utilisé (le WHERE utilise = 0 empêche un double usage)
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE codes_acces SET utilise = 1, date_utilisation = CURRENT_TIMESTAMP "
                                + "WHERE id = ? AND utilise = 0")) {
                    ps.setLong(1, codeId);
                    if (ps.executeUpdate() != 1) {
                        return new Resultat(false, CODE_INVALIDE);
                    }
                }

                // 5. Créer le compte avec la fonction et le service portés par le code
                try (PreparedStatement ps = c.prepareStatement("""
                        INSERT INTO utilisateurs
                            (nom_complet, nom_utilisateur, mot_de_passe_hash, fonction_id, service_id, code_id)
                        VALUES (?, ?, ?, ?, ?, ?)""")) {
                    ps.setString(1, nomComplet.trim());
                    ps.setString(2, id);
                    ps.setString(3, hash);
                    ps.setLong(4, fonctionId);
                    ps.setLong(5, serviceId);
                    ps.setLong(6, codeId);
                    ps.executeUpdate();
                }

                c.commit();   // tout a réussi : on valide
                return new Resultat(true, "Compte créé avec succès.");

            } catch (SQLException e) {
                c.rollback(); // une erreur : on annule tout
                throw e;
            }
        }
    }

    private static Utilisateur lire(ResultSet rs) throws SQLException {
        return new Utilisateur(rs.getLong("id"), rs.getString("nom_complet"),
                rs.getString("nom_utilisateur"), rs.getString("fonction"),
                rs.getInt("niveau"), rs.getString("service"));
    }

    // Renvoie l'utilisateur si l'identifiant et le mot de passe sont corrects, sinon null
    public static Utilisateur connecter(String identifiant, String motDePasse) throws SQLException {
        if (identifiant == null || motDePasse == null
                || motDePasse.getBytes(StandardCharsets.UTF_8).length > 72) {
            return null;
        }
        try (Connection c = BaseDeDonnees.connecter();
             PreparedStatement ps = c.prepareStatement(SELECT_UTILISATEUR + " WHERE u.nom_utilisateur = ?")) {
            ps.setString(1, identifiant.trim().toLowerCase());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    Securite.verifierMotDePasse(motDePasse, FAUX_HASH);
                    return null;
                }
                if (!Securite.verifierMotDePasse(motDePasse, rs.getString("mot_de_passe_hash"))) {
                    return null;
                }
                return lire(rs);
            }
        }
    }

    public static Utilisateur trouverParId(long id) throws SQLException {
        try (Connection c = BaseDeDonnees.connecter();
             PreparedStatement ps = c.prepareStatement(SELECT_UTILISATEUR + " WHERE u.id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? lire(rs) : null;
            }
        }
    }

    // Tous les utilisateurs (sert à savoir qui peut lire un salon, pour proposer les tags)
    public static List<Utilisateur> listerTous() throws SQLException {
        List<Utilisateur> liste = new ArrayList<>();
        try (Connection c = BaseDeDonnees.connecter();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(SELECT_UTILISATEUR + " ORDER BY u.nom_complet COLLATE NOCASE")) {
            while (rs.next()) {
                liste.add(lire(rs));
            }
        }
        return liste;
    }
}