package org.example;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class Administration {

    public record Options(List<String> fonctions, List<String> services) {}

    public record CodeInfo(long id, String fonction, String service, boolean utilise,
                           String dateCreation, String dateUtilisation, String utilisateur) {}

    public static boolean estAdmin(Comptes.Utilisateur u) {
        return u != null && "Administrateur".equals(u.fonction());
    }

    // Au premier démarrage : crée le compte « admin » avec un mot de passe aléatoire,
    // affiché une seule fois dans la console.
    public static void creerAdministrateurInitial() throws SQLException {
        try (Connection c = BaseDeDonnees.connecter();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("""
                 SELECT COUNT(*) FROM utilisateurs u
                 JOIN fonctions f ON f.id = u.fonction_id
                 WHERE f.nom = 'Administrateur'""")) {
            rs.next();
            if (rs.getInt(1) > 0) {
                return;   // un administrateur existe déjà
            }
        }

        String motDePasse = Securite.genererMotDePasse();
        String code = Comptes.creerCode("Administrateur", "Informatique");
        Comptes.Resultat r = Comptes.inscrire(code, "Administrateur", "admin", motDePasse);
        if (!r.ok()) {
            System.out.println("Impossible de créer l'administrateur : " + r.message());
            return;
        }
        System.out.println("""

            ============================================================
             PREMIER DÉMARRAGE : compte administrateur créé
               Identifiant   : admin
               Mot de passe  : %s
             Notez-le maintenant : il ne sera plus jamais affiché.
            ============================================================
            """.formatted(motDePasse));
    }

    // Les listes proposées dans le formulaire de création de code
    public static Options options() throws SQLException {
        return new Options(
                noms("SELECT nom FROM fonctions ORDER BY niveau DESC"),
                noms("SELECT nom FROM services ORDER BY nom"));
    }

    private static List<String> noms(String sql) throws SQLException {
        List<String> liste = new ArrayList<>();
        try (Connection c = BaseDeDonnees.connecter();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                liste.add(rs.getString(1));
            }
        }
        return liste;
    }

    // Les 200 derniers codes : utilisés ou non, avec la personne qui s'en est servie
    public static List<CodeInfo> listerCodes() throws SQLException {
        List<CodeInfo> codes = new ArrayList<>();
        try (Connection c = BaseDeDonnees.connecter();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("""
                 SELECT c.id, f.nom AS fonction, se.nom AS service, c.utilise,
                        c.date_creation, c.date_utilisation, u.nom_complet AS utilisateur
                 FROM codes_acces c
                 JOIN fonctions f  ON f.id  = c.fonction_id
                 JOIN services  se ON se.id = c.service_id
                 LEFT JOIN utilisateurs u ON u.code_id = c.id
                 ORDER BY c.id DESC
                 LIMIT 200""")) {
            while (rs.next()) {
                codes.add(new CodeInfo(rs.getLong("id"), rs.getString("fonction"),
                        rs.getString("service"), rs.getInt("utilise") == 1,
                        rs.getString("date_creation"), rs.getString("date_utilisation"),
                        rs.getString("utilisateur")));
            }
        }
        return codes;
    }

    // Supprime un code NON utilisé. Renvoie false s'il n'existe pas ou s'il est déjà utilisé.
    public static boolean supprimerCodeInutilise(long id) throws SQLException {
        try (Connection c = BaseDeDonnees.connecter();
             PreparedStatement ps = c.prepareStatement(
                     "DELETE FROM codes_acces WHERE id = ? AND utilise = 0")) {
            ps.setLong(1, id);
            return ps.executeUpdate() == 1;
        }
    }
}