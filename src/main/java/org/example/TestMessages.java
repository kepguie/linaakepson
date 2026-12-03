package org.example;

public class TestMessages {
    public static void main(String[] args) throws Exception {
        BaseDeDonnees.initialiser();

        Comptes.Utilisateur marie = Comptes.connecter("marie", "motdepasse1");
        if (marie == null) {
            System.out.println("Le compte « marie » est introuvable.");
            return;
        }
        System.out.println("Connectée : " + marie.nomComplet()
                + " (" + marie.fonction() + ", " + marie.service() + ")");

        // Numéros des salons, dans l'ordre de création :
        // 1 Général, 2 Direction, 3 Technique, 4 Commercial, 5 Comptabilité
        essai("1. Écrire dans Commercial (son service)", marie, 4, "Bonjour l'équipe commerciale !");
        essai("2. Écrire dans Général (niveau trop bas)", marie, 1, "Bonjour à tous");
        essai("3. Écrire dans Technique (autre service)", marie, 3, "Coucou");
        essai("4. Message vide", marie, 4, "   ");

        System.out.println("5. Historique de Commercial :");
        for (Messages.Message m : Messages.historique(marie, 4, 50)) {
            System.out.println("   [" + m.date() + "] " + m.auteur() + " : " + m.contenu());
        }

        System.out.println("6. Historique de Technique :");
        try {
            Messages.historique(marie, 3, 50);
            System.out.println("   PROBLÈME : l'accès aurait dû être refusé");
        } catch (SecurityException e) {
            System.out.println("   Accès refusé (normal) : " + e.getMessage());
        }
    }

    private static void essai(String titre, Comptes.Utilisateur u, long salonId, String texte) throws Exception {
        Messages.Envoi envoi = Messages.envoyer(u, salonId, texte);
        System.out.println(titre + " -> "
                + (envoi.ok() ? "envoyé (n° " + envoi.message().id() + ")" : "refusé : " + envoi.erreur()));
    }
}