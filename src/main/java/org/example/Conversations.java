package org.example;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class Conversations {

    // salonId : le numéro de la conversation privée avec ce collègue, ou null si elle n'existe pas encore
    public record Collegue(long id, String nomComplet, String fonction, String service,
                           Long salonId, boolean enLigne) {}

    private static final String SELECT_COLLEGUES = """
        SELECT u.id, u.nom_complet, f.nom AS fonction, se.nom AS service, cp.salon_id
        FROM utilisateurs u
        JOIN fonctions f  ON f.id  = u.fonction_id
        JOIN services  se ON se.id = u.service_id
        LEFT JOIN conversations_privees cp
               ON (cp.utilisateur_a = ? AND cp.utilisateur_b = u.id)
               OR (cp.utilisateur_b = ? AND cp.utilisateur_a = u.id)
        WHERE u.id <> ?
        """;

    private static List<Collegue> executer(long moiId, Long autreId) throws SQLException {
        String sql = SELECT_COLLEGUES
                + (autreId == null ? "" : " AND u.id = ?")
                + " ORDER BY u.nom_complet COLLATE NOCASE";
        List<Collegue> liste = new ArrayList<>();
        try (Connection c = BaseDeDonnees.connecter();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, moiId);
            ps.setLong(2, moiId);
            ps.setLong(3, moiId);
            if (autreId != null) {
                ps.setLong(4, autreId);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long salon = rs.getLong("salon_id");
                    boolean aSalon = !rs.wasNull();
                    long id = rs.getLong("id");
                    liste.add(new Collegue(id, rs.getString("nom_complet"), rs.getString("fonction"),
                            rs.getString("service"), aSalon ? salon : null, TempsReel.estEnLigne(id)));
                }
            }
        }
        return liste;
    }

    // Tous les autres employés, avec leur conversation privée si elle existe
    public static List<Collegue> collegues(Comptes.Utilisateur u) throws SQLException {
        return executer(u.id(), null);
    }

    // Ouvre (ou crée) la conversation privée avec un collègue. Renvoie null si ce collègue n'existe pas.
    public static Collegue ouvrir(Comptes.Utilisateur u, long autreId) throws SQLException {
        if (autreId == u.id() || executer(u.id(), autreId).isEmpty()) {
            return null;
        }
        long a = Math.min(u.id(), autreId);   // les deux numéros sont toujours rangés dans le même ordre
        long b = Math.max(u.id(), autreId);
        String nom = "prive:" + a + ":" + b;

        try (Connection c = BaseDeDonnees.connecter()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT OR IGNORE INTO salons (nom, service_id, niveau_min_ecriture) VALUES (?, NULL, 1)")) {
                    ps.setString(1, nom);
                    ps.executeUpdate();
                }
                long salonId;
                try (PreparedStatement ps = c.prepareStatement("SELECT id FROM salons WHERE nom = ?")) {
                    ps.setString(1, nom);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        salonId = rs.getLong(1);
                    }
                }
                try (PreparedStatement ps = c.prepareStatement("""
                        INSERT OR IGNORE INTO conversations_privees (salon_id, utilisateur_a, utilisateur_b)
                        VALUES (?, ?, ?)""")) {
                    ps.setLong(1, salonId);
                    ps.setLong(2, a);
                    ps.setLong(3, b);
                    ps.executeUpdate();
                }
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }
        return executer(u.id(), autreId).get(0);
    }
}