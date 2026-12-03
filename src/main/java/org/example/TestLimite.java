package org.example;

public class TestLimite {
    public static void main(String[] args) throws Exception {
        LimiteEssais limite = new LimiteEssais(3, 2000);

        for (int i = 1; i <= 4; i++) {
            long attente = limite.secondesRestantes("paul");
            System.out.println("Essai " + i + " : "
                    + (attente > 0 ? "BLOQUÉ (attendre environ " + attente + " s)" : "autorisé"));
            if (attente == 0) {
                limite.enregistrerEchec("paul");
            }
        }

        System.out.println("Autre utilisateur (marie) : "
                + (limite.secondesRestantes("marie") > 0 ? "bloqué" : "autorisé"));

        Thread.sleep(2500);
        System.out.println("Paul après 2,5 secondes : "
                + (limite.secondesRestantes("paul") > 0 ? "bloqué" : "autorisé"));

        for (int i = 0; i < 3; i++) {
            limite.enregistrerEchec("paul");
        }
        System.out.println("Paul après 3 nouveaux échecs : "
                + (limite.secondesRestantes("paul") > 0 ? "bloqué" : "autorisé"));
        limite.reinitialiser("paul");
        System.out.println("Paul après une connexion réussie : "
                + (limite.secondesRestantes("paul") > 0 ? "bloqué" : "autorisé"));
    }
}