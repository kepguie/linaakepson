package org.example;

public class TestComptes {
    public static void main(String[] args) throws Exception {
        // TEMPORAIRE : supprime l'ancienne table (vide) pour qu'elle soit recréée avec les bonnes colonnes
        BaseDeDonnees.initialiser();

        String code = Comptes.creerCode("Technicien", "Technique");
        System.out.println("Code remis : " + code);

        System.out.println("1. " + Comptes.inscrire(code, "Paul Mbarga", "paul", "motdepasse1"));
        System.out.println("2. (même code)        " + Comptes.inscrire(code, "Autre Personne", "autre", "motdepasse2"));
        System.out.println("3. (faux code)        " + Comptes.inscrire("AAAA-BBBB-CCCC", "Intrus", "intrus", "motdepasse3"));

        String code2 = Comptes.creerCode("Employé", "Commercial");
        System.out.println("4. (identifiant pris) " + Comptes.inscrire(code2, "Paul Bis", "PAUL", "motdepasse4"));
        System.out.println("5. (mot de passe court) " + Comptes.inscrire(code2, "Paul Bis", "paulbis", "abc"));
    }
}