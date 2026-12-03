package org.example;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class Messages {

    public static final int LONGUEUR_MAX = 2000;

    // À partir de ce niveau (chef de service), on peut supprimer les messages des autres
    // dans les salons où l'on a le droit d'écrire
    public static final int NIVEAU_MODERATEUR = 3;

    public static final int MENTIONS_MAX = 10;

    public record Mention(long id, String nom) {}

    public record Message(long id, long salonId, long auteurId, String auteur, String contenu,
                          String date, Long fichierId, String fichierNom, Long fichierTaille,
                          boolean supprime, List<Mention> mentions) {
        Message avecMentions(List<Mention> liste) {
            return new Message(id, salonId, auteurId, auteur, contenu, date, fichierId,
                    fichierNom, fichierTaille, supprime, liste);
        }
    }

    public record Envoi(Message message, String erreur) {
        public boolean ok() { return erreur == null; }
    }

    public record Suppression(boolean ok, int statut, String message, long salonId) {}

    private static final String SELECT_MESSAGE = """
        SELECT m.id, m.salon_id, m.utilisateur_id AS auteur_id, u.nom_complet AS auteur,
               m.contenu, m.date_envoi,
               f.id AS fichier_id, f.nom_original AS fichier_nom, f.taille AS fichier_taille,
               s.message_id AS supprime_id
        FROM messages m
        JOIN utilisateurs u ON u.id = m.utilisateur_id
        LEFT JOIN fichiers f ON f.message_id = m.id
        LEFT JOIN suppressions s ON s.message_id = m.id
        """;

    private static Message lire(ResultSet rs) throws SQLException {
        long fid = rs.getLong("fichier_id");
        boolean aFichier = !rs.wasNull();
        long taille = rs.getLong("fichier_taille");
        rs.getLong("supprime_id");
        boolean supprime = !rs.wasNull();
        return new Message(rs.getLong("id"), rs.getLong("salon_id"), rs.getLong("auteur_id"),
                rs.getString("auteur"), supprime ? "" : rs.getString("contenu"),
                rs.getString("date_envoi"),
                aFichier ? fid : null, rs.getString("fichier_nom"), aFichier ? taille : null,
                supprime, List.of());
    }

    // Ajoute à chaque message la liste des personnes qu'il tague (une seule requête pour tous)
    private static List<Message> ajouterMentions(Connection c, List<Message> messages) throws SQLException {
        if (messages.isEmpty()) {
            return messages;
        }
        StringBuilder marques = new StringBuilder();
        for (int i = 0; i < messages.size(); i++) {
            marques.append(i == 0 ? "?" : ",?");
        }
        String sql = "SELECT mn.message_id, u.id, u.nom_complet FROM mentions mn "
                + "JOIN utilisateurs u ON u.id = mn.utilisateur_id "
                + "WHERE mn.message_id IN (" + marques + ") ORDER BY u.nom_complet";

        Map<Long, List<Mention>> parMessage = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < messages.size(); i++) {
                ps.setLong(i + 1, messages.get(i).id());
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    parMessage.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                            .add(new Mention(rs.getLong(2), rs.getString(3)));
                }
            }
        }
        List<Message> resultat = new ArrayList<>();
        for (Message m : messages) {
            resultat.add(m.avecMentions(parMessage.getOrDefault(m.id(), List.of())));
        }
        return resultat;
    }

    // Renvoie un message d'erreur si l'utilisateur ne peut pas écrire dans ce salon, sinon null.
    // Un salon interdit répond comme un salon inexistant.
    public static String verifierEcriture(Comptes.Utilisateur u, long salonId) throws SQLException {
        Salons.Salon salon = Salons.trouver(salonId);
        if (salon == null || !Salons.peutLire(u, salon)) {
            return "Salon introuvable.";
        }
        if (!Salons.peutEcrire(u, salon)) {
            return "Vous n'avez pas le droit d'écrire dans ce salon.";
        }
        return null;
    }

    private static long insererMessage(Connection c, long utilisateurId, long salonId, String contenu)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO messages (salon_id, utilisateur_id, contenu) VALUES (?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, salonId);
            ps.setLong(2, utilisateurId);
            ps.setString(3, contenu);
            ps.executeUpdate();
            try (ResultSet cles = ps.getGeneratedKeys()) {
                cles.next();
                return cles.getLong(1);
            }
        }
    }

    private static Message relire(Connection c, long id) throws SQLException {
        Message m;
        try (PreparedStatement ps = c.prepareStatement(SELECT_MESSAGE + " WHERE m.id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                m = lire(rs);
            }
        }
        return ajouterMentions(c, List.of(m)).get(0);
    }

    // Garde seulement les tags valides : la personne existe, peut lire ce salon,
    // et son nom figure vraiment dans le texte. Le reste est ignoré sans erreur.
    private static List<Mention> validerMentions(Comptes.Utilisateur auteur, Salons.Salon salon,
                                                 String texte, List<Long> ids) throws SQLException {
        List<Mention> valides = new ArrayList<>();
        if (ids == null || salon == null) {
            return valides;
        }
        Set<Long> vus = new HashSet<>();
        for (Long id : ids) {
            if (id == null || id == auteur.id() || !vus.add(id) || valides.size() >= MENTIONS_MAX) {
                continue;
            }
            Comptes.Utilisateur cible = Comptes.trouverParId(id);
            if (cible != null && Salons.peutLire(cible, salon)
                    && texte.contains("@" + cible.nomComplet())) {
                valides.add(new Mention(cible.id(), cible.nomComplet()));
            }
        }
        return valides;
    }

    public static Envoi envoyer(Comptes.Utilisateur u, long salonId, String contenu) throws SQLException {
        return envoyer(u, salonId, contenu, null);
    }

    public static Envoi envoyer(Comptes.Utilisateur u, long salonId, String contenu,
                                List<Long> mentionIds) throws SQLException {
        if (contenu == null || contenu.isBlank()) {
            return new Envoi(null, "Message vide.");
        }
        String texte = contenu.strip();
        if (texte.length() > LONGUEUR_MAX) {
            return new Envoi(null, "Message trop long (" + LONGUEUR_MAX + " caractères maximum).");
        }
        String erreur = verifierEcriture(u, salonId);
        if (erreur != null) {
            return new Envoi(null, erreur);
        }
        List<Mention> mentions = validerMentions(u, Salons.trouver(salonId), texte, mentionIds);

        try (Connection c = BaseDeDonnees.connecter()) {
            c.setAutoCommit(false);
            try {
                long id = insererMessage(c, u.id(), salonId, texte);
                for (Mention mention : mentions) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO mentions (message_id, utilisateur_id) VALUES (?, ?)")) {
                        ps.setLong(1, id);
                        ps.setLong(2, mention.id());
                        ps.executeUpdate();
                    }
                }
                c.commit();
                return new Envoi(relire(c, id), null);
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }
    }

    // Enregistre un message de type « fichier » : le message et sa ligne dans « fichiers » ensemble
    public static Envoi envoyerFichier(Comptes.Utilisateur u, long salonId, String nomOriginal,
                                       Fichiers.Stocke stocke) throws SQLException {
        String erreur = verifierEcriture(u, salonId);
        if (erreur != null) {
            return new Envoi(null, erreur);
        }
        try (Connection c = BaseDeDonnees.connecter()) {
            c.setAutoCommit(false);
            try {
                long messageId = insererMessage(c, u.id(), salonId, nomOriginal);
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO fichiers (message_id, nom_original, nom_stockage, taille) VALUES (?, ?, ?, ?)")) {
                    ps.setLong(1, messageId);
                    ps.setString(2, nomOriginal);
                    ps.setString(3, stocke.nomStockage());
                    ps.setLong(4, stocke.taille());
                    ps.executeUpdate();
                }
                c.commit();
                return new Envoi(relire(c, messageId), null);
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }
    }

    // Supprime un message (et son fichier) : efface le contenu, garde une trace de qui et quand.
    // Un message qu'on ne peut pas voir répond « introuvable », comme un message qui n'existe pas.
    public static Suppression supprimer(Comptes.Utilisateur u, long messageId) throws SQLException {
        Suppression introuvable = new Suppression(false, 404, "Message introuvable.", 0);
        long salonId = 0;
        long auteurId = 0;
        String nomStockage = null;

        try (Connection c = BaseDeDonnees.connecter()) {
            try (PreparedStatement ps = c.prepareStatement("""
                    SELECT m.salon_id, m.utilisateur_id, s.message_id AS supprime_id, f.nom_stockage
                    FROM messages m
                    LEFT JOIN suppressions s ON s.message_id = m.id
                    LEFT JOIN fichiers f ON f.message_id = m.id
                    WHERE m.id = ?""")) {
                ps.setLong(1, messageId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return introuvable;
                    }
                    salonId = rs.getLong("salon_id");
                    auteurId = rs.getLong("utilisateur_id");
                    rs.getLong("supprime_id");
                    if (!rs.wasNull()) {
                        return introuvable;   // déjà supprimé
                    }
                    nomStockage = rs.getString("nom_stockage");
                }
            }

            Salons.Salon salon = Salons.trouver(salonId);
            if (salon == null || !Salons.peutLire(u, salon)) {
                return introuvable;
            }
            boolean estAuteur = (auteurId == u.id());
            // Pas de modération dans une conversation privée : seul l'auteur peut y supprimer
            boolean estModerateur = !salon.estPrive()
                    && u.niveau() >= NIVEAU_MODERATEUR && Salons.peutEcrire(u, salon);
            if (!estAuteur && !estModerateur) {
                return new Suppression(false, 403,
                        "Vous n'avez pas le droit de supprimer ce message.", 0);
            }

            c.setAutoCommit(false);
            try {
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT OR IGNORE INTO suppressions (message_id, supprime_par) VALUES (?, ?)")) {
                    ps.setLong(1, messageId);
                    ps.setLong(2, u.id());
                    if (ps.executeUpdate() != 1) {   // quelqu'un l'a supprimé entre-temps
                        c.rollback();
                        return introuvable;
                    }
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE messages SET contenu = '' WHERE id = ?")) {
                    ps.setLong(1, messageId);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "DELETE FROM fichiers WHERE message_id = ?")) {
                    ps.setLong(1, messageId);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "DELETE FROM mentions WHERE message_id = ?")) {
                    ps.setLong(1, messageId);
                    ps.executeUpdate();
                }
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }

        if (nomStockage != null) {
            Fichiers.supprimer(nomStockage);   // le fichier part du disque après la validation en base
        }
        return new Suppression(true, 200, "Message supprimé.", salonId);
    }

    // Les derniers messages d'un salon, du plus ancien au plus récent.
    // Lance une SecurityException si l'utilisateur n'a pas le droit de voir ce salon.
    public static List<Message> historique(Comptes.Utilisateur u, long salonId, int limite) throws SQLException {
        Salons.Salon salon = Salons.trouver(salonId);
        if (salon == null || !Salons.peutLire(u, salon)) {
            throw new SecurityException("Accès refusé.");
        }

        List<Message> messages = new ArrayList<>();
        try (Connection c = BaseDeDonnees.connecter()) {
            try (PreparedStatement ps = c.prepareStatement(
                    SELECT_MESSAGE + " WHERE m.salon_id = ? ORDER BY m.id DESC LIMIT ?")) {
                ps.setLong(1, salonId);
                ps.setInt(2, Math.min(Math.max(limite, 1), 200));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        messages.add(lire(rs));
                    }
                }
            }
            Collections.reverse(messages);
            return ajouterMentions(c, messages);
        }
    }
}