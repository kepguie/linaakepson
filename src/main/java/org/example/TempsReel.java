package org.example;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import io.javalin.websocket.WsConfig;
import io.javalin.websocket.WsContext;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class TempsReel {

    private record Client(WsContext ctx, Comptes.Utilisateur utilisateur) {}

    // Ce qu'envoie la page. Sans « type », c'est un message de discussion (ancien format).
    // Types d'appel : appel.demarrer, appel.repondre, appel.signal, appel.quitter
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Entrant(String type, Long salonId, String contenu, List<Long> mentions,
                          List<Long> invites, Boolean video, String appelId, Boolean accepte,
                          Long vers, JsonNode signal) {}

    // Ce que le serveur envoie : {"type": "message", "suppression", "presence", "appel.…" ou "erreur", "donnees": ...}
    public record Evenement(String type, Object donnees) {}

    public record MessageSupprime(long messageId, long salonId) {}

    public record Presence(long utilisateurId, boolean enLigne) {}

    // Les personnes actuellement connectées, par numéro de connexion
    private static final Map<String, Client> CLIENTS = new ConcurrentHashMap<>();

    public static void configurer(WsConfig ws) {

        ws.onConnect(ctx -> {
            Long id = Tickets.consommer(ctx.queryParam("ticket"));
            Comptes.Utilisateur u = (id == null) ? null : Comptes.trouverParId(id);
            if (u == null) {
                ctx.closeSession(4401, "Non autorisé");
                return;
            }
            boolean premiereConnexion = !estEnLigne(u.id());
            CLIENTS.put(ctx.sessionId(), new Client(ctx, u));
            if (premiereConnexion) {
                diffuserATous(new Evenement("presence", new Presence(u.id(), true)));
            }
        });

        ws.onMessage(ctx -> {
            Client client = CLIENTS.get(ctx.sessionId());
            if (client == null) {
                ctx.closeSession(4401, "Non autorisé");
                return;
            }
            try {
                Entrant entrant = ctx.messageAsClass(Entrant.class);
                Comptes.Utilisateur u = client.utilisateur();
                String type = (entrant.type() == null) ? "message" : entrant.type();

                switch (type) {
                    case "message" -> {
                        if (entrant.salonId() == null) {
                            ctx.send(new Evenement("erreur", "Conversation inconnue."));
                            return;
                        }
                        // Les droits sont revérifiés ICI, à chaque message
                        Messages.Envoi envoi = Messages.envoyer(
                                u, entrant.salonId(), entrant.contenu(), entrant.mentions());
                        if (!envoi.ok()) {
                            ctx.send(new Evenement("erreur", envoi.erreur()));
                            return;
                        }
                        diffuser(envoi.message());
                    }
                    case "appel.demarrer" -> Appels.demarrer(ctx.sessionId(), u, entrant.salonId(),
                            entrant.invites(), Boolean.TRUE.equals(entrant.video()));
                    case "appel.repondre" -> Appels.repondre(ctx.sessionId(), u, entrant.appelId(),
                            Boolean.TRUE.equals(entrant.accepte()));
                    case "appel.signal" -> Appels.signaler(ctx.sessionId(), u, entrant.appelId(),
                            entrant.vers(), entrant.signal());
                    case "appel.quitter" -> Appels.quitter(ctx.sessionId(), u, entrant.appelId());
                    default -> ctx.send(new Evenement("erreur", "Message inconnu."));
                }
            } catch (Exception e) {
                e.printStackTrace();
                ctx.send(new Evenement("erreur", "Message illisible."));
            }
        });

        ws.onClose(ctx -> retirer(ctx.sessionId()));
        ws.onError(ctx -> retirer(ctx.sessionId()));
    }

    // Vrai si cette personne a au moins une connexion ouverte (PC et téléphone comptent pour une seule)
    public static boolean estEnLigne(long utilisateurId) {
        for (Client client : CLIENTS.values()) {
            if (client.utilisateur().id() == utilisateurId) {
                return true;
            }
        }
        return false;
    }

    private static void envoyer(Client client, Evenement evenement) {
        boolean echec = false;
        synchronized (client) {   // une seule écriture à la fois par connexion
            try {
                client.ctx().send(evenement);
            } catch (Exception e) {
                echec = true;
            }
        }
        if (echec) {
            retirer(client.ctx().sessionId());   // hors du verrou ci-dessus, pour éviter un blocage mutuel
        }
    }

    private static void diffuserATous(Evenement evenement) {
        for (Client client : CLIENTS.values()) {
            envoyer(client, evenement);
        }
    }

    // Envoi à une connexion précise (utilisé par les appels)
    public static void envoyerASession(String sessionId, String type, Object donnees) {
        Client client = CLIENTS.get(sessionId);
        if (client != null) {
            envoyer(client, new Evenement(type, donnees));
        }
    }

    // Envoi à toutes les connexions d'une personne (PC et téléphone)
    public static void envoyerAUtilisateur(long utilisateurId, String type, Object donnees) {
        for (Client client : CLIENTS.values()) {
            if (client.utilisateur().id() == utilisateurId) {
                envoyer(client, new Evenement(type, donnees));
            }
        }
    }

    // Pareil, sauf la connexion indiquée
    public static void envoyerAUtilisateurSauf(long utilisateurId, String sessionId, String type, Object donnees) {
        for (Client client : CLIENTS.values()) {
            if (client.utilisateur().id() == utilisateurId && !client.ctx().sessionId().equals(sessionId)) {
                envoyer(client, new Evenement(type, donnees));
            }
        }
    }

    // Retire une connexion : la personne quitte son appel ; si c'était sa dernière connexion, elle passe « hors ligne »
    private static void retirer(String sessionId) {
        Client retire = CLIENTS.remove(sessionId);
        if (retire == null) {
            return;
        }
        Appels.deconnexion(sessionId, retire.utilisateur().id());
        if (!estEnLigne(retire.utilisateur().id())) {
            diffuserATous(new Evenement("presence", new Presence(retire.utilisateur().id(), false)));
        }
    }

    // Envoie l'événement à toutes les personnes connectées qui ont le droit de lire ce salon
    private static void envoyerAuxLecteurs(Salons.Salon salon, Evenement evenement) {
        for (Client client : CLIENTS.values()) {
            if (Salons.peutLire(client.utilisateur(), salon)) {
                envoyer(client, evenement);
            }
        }
    }

    public static void diffuser(Messages.Message message) throws SQLException {
        Salons.Salon salon = Salons.trouver(message.salonId());
        if (salon != null) {
            envoyerAuxLecteurs(salon, new Evenement("message", message));
        }
    }

    public static void diffuserSuppression(long messageId, long salonId) throws SQLException {
        Salons.Salon salon = Salons.trouver(salonId);
        if (salon != null) {
            envoyerAuxLecteurs(salon, new Evenement("suppression", new MessageSupprime(messageId, salonId)));
        }
    }
}