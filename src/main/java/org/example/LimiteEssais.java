package org.example;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

public class LimiteEssais {

    private final int maxEchecs;
    private final long fenetreMs;

    // Pour chaque clé, les heures des échecs récents (du plus ancien au plus récent)
    private final Map<String, Deque<Long>> echecs = new HashMap<>();

    public LimiteEssais(int maxEchecs, long fenetreMs) {
        this.maxEchecs = maxEchecs;
        this.fenetreMs = fenetreMs;
    }

    // Renvoie 0 si la clé n'est pas bloquée, sinon le nombre de secondes à attendre
    public synchronized long secondesRestantes(String cle) {
        Deque<Long> liste = echecs.get(cle);
        if (liste == null) {
            return 0;
        }
        purger(liste);
        if (liste.isEmpty()) {
            echecs.remove(cle);
            return 0;
        }
        if (liste.size() < maxEchecs) {
            return 0;
        }
        // Le blocage cesse quand le plus ancien échec sort de la fenêtre
        long fin = liste.peekFirst() + fenetreMs;
        return Math.max(1, (fin - System.currentTimeMillis() + 999) / 1000);
    }

    public synchronized void enregistrerEchec(String cle) {
        nettoyer();
        Deque<Long> liste = echecs.computeIfAbsent(cle, k -> new ArrayDeque<>());
        purger(liste);
        liste.addLast(System.currentTimeMillis());
    }

    public synchronized void reinitialiser(String cle) {
        echecs.remove(cle);
    }

    // Oublie les échecs trop anciens
    private void purger(Deque<Long> liste) {
        long limite = System.currentTimeMillis() - fenetreMs;
        while (!liste.isEmpty() && liste.peekFirst() < limite) {
            liste.pollFirst();
        }
    }

    // Évite que la mémoire grossisse si on essaie des milliers de clés différentes
    private void nettoyer() {
        if (echecs.size() < 1000) {
            return;
        }
        echecs.values().removeIf(liste -> {
            purger(liste);
            return liste.isEmpty();
        });
    }
}