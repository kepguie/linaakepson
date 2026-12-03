package org.example;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class Salons {

    // Niveau à partir duquel on voit tous les salons de service (4 = Directeur et plus)
    public static final int NIVEAU_HAUT_CADRE = 4;

    // true  : l'Administrateur (niveau 5) lit et écrit partout, comme les hauts cadres.
    // false : il ne voit que le Général et le salon de son service.
    public static final boolean ADMIN_ACCES_TOUS_LES_SALONS = false;

    // Une conversation privée a deux participants ; pour un salon ordinaire ils valent null
    public record Salon(long id, String nom, String service, int niveauMinEcriture,
                        Long participantA, Long participantB) {
        public boolean estPrive() {
            return participantA != null;
        }
    }

    public record SalonAcces(long id, String nom, String service, boolean peutEcrire) {}

    private static boolean voitTout(Comptes.Utilisateur u) {
        if (!ADMIN_ACCES_TOUS_LES_SALONS && "Administrateur".equals(u.fonction())) {
            return false;
        }
        return u.niveau() >= NIVEAU_HAUT_CADRE;
    }

    // Règle de lecture
    public static boolean peutLire(Comptes.Utilisateur u, Salon salon) {
        // Conversation privée : seulement les deux participants, personne d'autre (hauts cadres compris)
        if (salon.estPrive()) {
            return u.id() == salon.participantA() || u.id() == salon.participantB();
        }
        return salon.service() == null                  // salon ouvert à tous (le Général)
                || salon.service().equals(u.service())  // salon de son propre service
                || voitTout(u);                         // hauts cadres
    }

    // Règle d'écriture : pouvoir lire ET atteindre le niveau minimum du salon
    public static boolean peutEcrire(Comptes.Utilisateur u, Salon salon) {
        return peutLire(u, salon) && u.niveau() >= salon.niveauMinEcriture();
    }

    private static final String SELECT_SALONS = """
        SELECT sa.id, sa.nom, se.nom AS service, sa.niveau_min_ecriture,
               cp.utilisateur_a, cp.utilisateur_b
        FROM salons sa
        LEFT JOIN services se ON se.id = sa.service_id
        LEFT JOIN conversations_privees cp ON cp.salon_id = sa.id
        """;

    private static Salon lire(ResultSet rs) throws SQLException {
        long a = rs.getLong("utilisateur_a");
        boolean prive = !rs.wasNull();
        long b = rs.getLong("utilisateur_b");
        return new Salon(rs.getLong("id"), rs.getString("nom"), rs.getString("service"),
                rs.getInt("niveau_min_ecriture"), prive ? a : null, prive ? b : null);
    }

    // Les salons ORDINAIRES visibles par cet utilisateur (les conversations privées ont leur propre liste)
    public static List<SalonAcces> listerPour(Comptes.Utilisateur u) throws SQLException {
        List<SalonAcces> resultat = new ArrayList<>();
        try (Connection c = BaseDeDonnees.connecter();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery(SELECT_SALONS + " ORDER BY sa.id")) {
            while (rs.next()) {
                Salon salon = lire(rs);
                if (!salon.estPrive() && peutLire(u, salon)) {
                    resultat.add(new SalonAcces(salon.id(), salon.nom(), salon.service(),
                            peutEcrire(u, salon)));
                }
            }
        }
        return resultat;
    }

    // Un salon par son numéro (null s'il n'existe pas) : sert à vérifier les droits à chaque opération
    public static Salon trouver(long id) throws SQLException {
        try (Connection c = BaseDeDonnees.connecter();
             var ps = c.prepareStatement(SELECT_SALONS + " WHERE sa.id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? lire(rs) : null;
            }
        }
    }
    public record Membre(long id, String nomComplet, String fonction, String service) {}

    // Les personnes qui peuvent lire ce salon, sauf la personne indiquée (celle qui demande)
    public static List<Membre> membres(Salon salon, long exceptId) throws SQLException {
        List<Membre> liste = new ArrayList<>();
        for (Comptes.Utilisateur u : Comptes.listerTous()) {
            if (u.id() != exceptId && peutLire(u, salon)) {
                liste.add(new Membre(u.id(), u.nomComplet(), u.fonction(), u.service()));
            }
        }
        return liste;
    }
}