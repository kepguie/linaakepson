package org.example;

import com.fasterxml.jackson.databind.JsonNode;

import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

// Gère les appels : qui appelle qui, qui a décroché, et relaie les messages de mise en relation.
// L'audio et la vidéo, eux, ne passent jamais par le serveur.
public class Appels {

    // Nombre maximum de personnes dans un même appel (chacune envoie son flux à toutes les autres)
    public static final int PARTICIPANTS_MAX = 6;
    public static final long SONNERIE_SECONDES = 30;

    public record Personne(long id, String nom) {}
    public record Cree(String appelId, long salonId, boolean video, List<Personne> invites) {}
    public record AppelEntrant(String appelId, long salonId, String salonNom, boolean salonPrive,
                               Personne de, boolean video, List<Personne> invites) {}
    public record Participants(String appelId, long salonId, boolean video, List<Personne> participants) {}
    public record Arrivee(String appelId, Personne utilisateur) {}
    public record Signal(String appelId, long de, JsonNode signal) {}

    private static final class Appel {
        final String id;
        final long salonId;
        final boolean video;
        final Set<Long> invites = new HashSet<>();                      // appelés qui n'ont pas encore répondu
        final Map<Long, String> participants = new LinkedHashMap<>();   // personne -> connexion qui a décroché
        final Map<Long, String> noms = new HashMap<>();

        Appel(String id, long salonId, boolean video) {
            this.id = id;
            this.salonId = salonId;
            this.video = video;
        }
    }

    // Tout l'état des appels est protégé par ce verrou : un seul message est traité à la fois
    private static final Object VERROU = new Object();
    private static final Map<String, Appel> APPELS = new HashMap<>();
    private static final Map<Long, String> PAR_UTILISATEUR = new HashMap<>();   // personne -> appel où elle se trouve
    private static final LimiteEssais DEMARRAGES = new LimiteEssais(10, 60_000);   // 10 appels par minute
    private static final SecureRandom ALEA = new SecureRandom();
    private static final ScheduledExecutorService PLANIFICATEUR =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "appels-sonnerie");
                t.setDaemon(true);
                return t;
            });

    private static String nouvelIdentifiant() {
        byte[] octets = new byte[8];
        ALEA.nextBytes(octets);
        return HexFormat.of().formatHex(octets);
    }

    private static void erreur(String session, String message) {
        TempsReel.envoyerASession(session, "appel.erreur", Map.of("message", message));
    }

    private static List<Personne> personnes(Appel a, Iterable<Long> ids) {
        List<Personne> liste = new ArrayList<>();
        for (Long id : ids) {
            liste.add(new Personne(id, a.noms.getOrDefault(id, "Participant")));
        }
        return liste;
    }

    public static void demarrer(String session, Comptes.Utilisateur u, Long salonId,
                                List<Long> invitesDemandes, boolean video) throws SQLException {
        synchronized (VERROU) {
            if (salonId == null) {
                erreur(session, "Conversation inconnue.");
                return;
            }
            String cle = String.valueOf(u.id());
            long attente = DEMARRAGES.secondesRestantes(cle);
            if (attente > 0) {
                erreur(session, "Trop d'appels en peu de temps. Réessayez dans " + attente + " s.");
                return;
            }
            if (PAR_UTILISATEUR.containsKey(u.id())) {
                erreur(session, "Vous êtes déjà en appel.");
                return;
            }
            Salons.Salon salon = Salons.trouver(salonId);
            if (salon == null || !Salons.peutLire(u, salon)) {
                erreur(session, "Conversation introuvable.");
                return;
            }

            // Les personnes que l'on peut appeler ici : celles qui peuvent lire ce salon
            // (dans une conversation privée : l'autre personne)
            Map<Long, String> possibles = new LinkedHashMap<>();
            for (Salons.Membre m : Salons.membres(salon, u.id())) {
                possibles.put(m.id(), m.nomComplet());
            }
            Set<Long> souhaites = new LinkedHashSet<>();
            if (salon.estPrive()) {
                souhaites.addAll(possibles.keySet());
            } else if (invitesDemandes != null) {
                for (Long id : invitesDemandes) {
                    if (id != null && possibles.containsKey(id)) {
                        souhaites.add(id);   // les personnes qui ne peuvent pas lire ce salon sont ignorées
                    }
                }
            }
            if (souhaites.isEmpty()) {
                erreur(session, "Choisissez au moins une personne à appeler.");
                return;
            }

            // On n'appelle que les personnes en ligne et libres
            Appel appel = new Appel(nouvelIdentifiant(), salon.id(), video);
            int occupees = 0;
            for (Long id : souhaites) {
                if (appel.invites.size() >= PARTICIPANTS_MAX - 1) {
                    break;
                }
                if (!TempsReel.estEnLigne(id)) {
                    continue;
                }
                if (PAR_UTILISATEUR.containsKey(id)) {
                    occupees++;
                    continue;
                }
                appel.invites.add(id);
                appel.noms.put(id, possibles.get(id));
            }
            if (appel.invites.isEmpty()) {
                erreur(session, occupees > 0
                        ? "Les personnes appelées sont déjà en appel."
                        : "Les personnes appelées ne sont pas en ligne.");
                return;
            }

            appel.participants.put(u.id(), session);
            appel.noms.put(u.id(), u.nomComplet());
            APPELS.put(appel.id, appel);
            PAR_UTILISATEUR.put(u.id(), appel.id);
            DEMARRAGES.enregistrerEchec(cle);   // compte cet appel

            List<Personne> invites = personnes(appel, new ArrayList<>(appel.invites));
            TempsReel.envoyerASession(session, "appel.cree",
                    new Cree(appel.id, salon.id(), video, invites));

            String nomSalon = salon.estPrive() ? u.nomComplet() : salon.nom();
            AppelEntrant entrant = new AppelEntrant(appel.id, salon.id(), nomSalon, salon.estPrive(),
                    new Personne(u.id(), u.nomComplet()), video, invites);
            for (Long id : new ArrayList<>(appel.invites)) {
                TempsReel.envoyerAUtilisateur(id, "appel.entrant", entrant);
            }

            String appelId = appel.id;
            PLANIFICATEUR.schedule(() -> expirer(appelId), SONNERIE_SECONDES, TimeUnit.SECONDS);
        }
    }

    public static void repondre(String session, Comptes.Utilisateur u, String appelId, boolean accepte) {
        synchronized (VERROU) {
            Appel a = APPELS.get(appelId);
            if (a == null || !a.invites.contains(u.id())) {
                // appel déjà terminé, pris sur un autre appareil, ou jamais adressé à cette personne
                TempsReel.envoyerASession(session, "appel.annule", Map.of("appelId", String.valueOf(appelId)));
                return;
            }
            a.invites.remove(u.id());
            // La sonnerie s'arrête sur les autres appareils de cette personne
            TempsReel.envoyerAUtilisateurSauf(u.id(), session, "appel.annule", Map.of("appelId", a.id));

            if (!accepte) {
                for (String s : new ArrayList<>(a.participants.values())) {
                    TempsReel.envoyerASession(s, "appel.refus",
                            Map.of("appelId", a.id, "utilisateurId", u.id(), "nom", u.nomComplet()));
                }
                if (a.invites.isEmpty() && a.participants.size() <= 1) {
                    terminer(a, "Appel refusé.");
                }
                return;
            }

            if (PAR_UTILISATEUR.containsKey(u.id())) {
                erreur(session, "Vous êtes déjà en appel.");
                return;
            }
            if (a.participants.size() >= PARTICIPANTS_MAX) {
                erreur(session, "L'appel est complet.");
                return;
            }

            // Celui qui décroche reçoit la liste des présents et leur envoie une offre ;
            // les présents sont prévenus de son arrivée
            List<Personne> presents = personnes(a, new ArrayList<>(a.participants.keySet()));
            List<String> sessionsPresentes = new ArrayList<>(a.participants.values());
            a.participants.put(u.id(), session);
            a.noms.put(u.id(), u.nomComplet());
            PAR_UTILISATEUR.put(u.id(), a.id);

            TempsReel.envoyerASession(session, "appel.participants",
                    new Participants(a.id, a.salonId, a.video, presents));
            Arrivee arrivee = new Arrivee(a.id, new Personne(u.id(), u.nomComplet()));
            for (String s : sessionsPresentes) {
                TempsReel.envoyerASession(s, "appel.arrivee", arrivee);
            }
        }
    }

    // Relaie un message de mise en relation (offre, réponse, adresse réseau) à un autre participant
    public static void signaler(String session, Comptes.Utilisateur u, String appelId, Long vers, JsonNode signal) {
        synchronized (VERROU) {
            Appel a = APPELS.get(appelId);
            if (a == null || vers == null || signal == null) {
                return;
            }
            // Seule la connexion qui a décroché peut signaler, et seulement à un autre participant
            if (!session.equals(a.participants.get(u.id()))) {
                return;
            }
            String cible = a.participants.get(vers);
            if (cible == null || vers == u.id()) {
                return;
            }
            TempsReel.envoyerASession(cible, "appel.signal", new Signal(a.id, u.id(), signal));
        }
    }

    public static void quitter(String session, Comptes.Utilisateur u, String appelId) {
        synchronized (VERROU) {
            Appel a = APPELS.get(appelId);
            if (a == null || !session.equals(a.participants.get(u.id()))) {
                return;
            }
            retirerParticipant(a, u.id());
        }
    }

    // Appelé quand une connexion se ferme : la personne quitte son appel
    public static void deconnexion(String session, long utilisateurId) {
        synchronized (VERROU) {
            String appelId = PAR_UTILISATEUR.get(utilisateurId);
            if (appelId == null) {
                return;
            }
            Appel a = APPELS.get(appelId);
            if (a != null && session.equals(a.participants.get(utilisateurId))) {
                retirerParticipant(a, utilisateurId);
            }
        }
    }

    private static void retirerParticipant(Appel a, long utilisateurId) {
        a.participants.remove(utilisateurId);
        PAR_UTILISATEUR.remove(utilisateurId);
        for (String s : new ArrayList<>(a.participants.values())) {
            TempsReel.envoyerASession(s, "appel.depart",
                    Map.of("appelId", a.id, "utilisateurId", utilisateurId));
        }
        if (a.participants.size() <= 1) {
            terminer(a, "Appel terminé.");   // il ne reste qu'une personne : plus d'appel
        }
    }

    // Arrête l'appel pour tout le monde, y compris la sonnerie de ceux qui n'ont pas répondu
    private static void terminer(Appel a, String raison) {
        APPELS.remove(a.id);
        Map<Long, String> presents = new LinkedHashMap<>(a.participants);
        List<Long> sonnent = new ArrayList<>(a.invites);
        a.participants.clear();
        a.invites.clear();
        for (Map.Entry<Long, String> e : presents.entrySet()) {
            PAR_UTILISATEUR.remove(e.getKey());
            TempsReel.envoyerASession(e.getValue(), "appel.termine", Map.of("appelId", a.id, "raison", raison));
        }
        for (Long id : sonnent) {
            TempsReel.envoyerAUtilisateur(id, "appel.annule", Map.of("appelId", a.id));
        }
    }

    // Fin de la sonnerie : ceux qui n'ont pas répondu sont abandonnés
    private static void expirer(String appelId) {
        synchronized (VERROU) {
            Appel a = APPELS.get(appelId);
            if (a == null) {
                return;
            }
            for (Long id : new ArrayList<>(a.invites)) {
                TempsReel.envoyerAUtilisateur(id, "appel.annule", Map.of("appelId", a.id));
            }
            a.invites.clear();
            if (a.participants.size() <= 1) {
                terminer(a, "Pas de réponse.");
            }
        }
    }
}