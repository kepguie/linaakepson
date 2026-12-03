package org.example;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class Tickets {

    private static final long DUREE_MS = 30_000;   // un ticket vit 30 secondes
    private static final SecureRandom ALEA = new SecureRandom();

    private record Ticket(long utilisateurId, long expiration) {}

    private static final Map<String, Ticket> TICKETS = new ConcurrentHashMap<>();

    public static String creer(long utilisateurId) {
        nettoyer();
        byte[] octets = new byte[32];
        ALEA.nextBytes(octets);
        String ticket = HexFormat.of().formatHex(octets);
        TICKETS.put(ticket, new Ticket(utilisateurId, System.currentTimeMillis() + DUREE_MS));
        return ticket;
    }

    // Renvoie le numéro d'utilisateur, ou null si le ticket est inconnu, expiré ou déjà utilisé
    public static Long consommer(String ticket) {
        if (ticket == null) {
            return null;
        }
        Ticket t = TICKETS.remove(ticket);   // remove : un ticket ne sert qu'une seule fois
        if (t == null || t.expiration() < System.currentTimeMillis()) {
            return null;
        }
        return t.utilisateurId();
    }

    private static void nettoyer() {
        long maintenant = System.currentTimeMillis();
        TICKETS.values().removeIf(t -> t.expiration() < maintenant);
    }
}