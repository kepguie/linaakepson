package org.example;

public class GenererCode {
    public static void main(String[] args) throws Exception {
        BaseDeDonnees.initialiser();
        // Change la fonction et le service selon la personne à qui le code est destiné
        String code = Comptes.creerCode("Employé", "Commercial");
        System.out.println("Code à remettre : " + code);
    }
}