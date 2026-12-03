package org.example;

public class TestSalons {
    public static void main(String[] args) throws Exception {
        BaseDeDonnees.initialiser();

        afficher(new Comptes.Utilisateur(1, "Employé commercial", "emp", "Employé", 1, "Commercial"));
        afficher(new Comptes.Utilisateur(2, "Technicien", "tech", "Technicien", 2, "Technique"));
        afficher(new Comptes.Utilisateur(3, "Chef commercial", "chef", "Chef de service", 3, "Commercial"));
        afficher(new Comptes.Utilisateur(4, "Directeur", "dir", "Directeur", 4, "Direction"));
        afficher(new Comptes.Utilisateur(5, "Administrateur", "admin", "Administrateur", 5, "Direction"));
    }

    private static void afficher(Comptes.Utilisateur u) throws Exception {
        System.out.println("--- " + u.nomComplet() + " (niveau " + u.niveau() + ", service " + u.service() + ")");
        for (Salons.SalonAcces s : Salons.listerPour(u)) {
            System.out.println("   " + s.nom() + " : " + (s.peutEcrire() ? "lecture et écriture" : "lecture seule"));
        }
    }
}