package org.example;

public class TestSecurite {
    public static void main(String[] args) {
        String hash = Securite.hasherMotDePasse("MonMotDePasse1");
        System.out.println("Empreinte : " + hash);
        System.out.println("Bon mot de passe : " + Securite.verifierMotDePasse("MonMotDePasse1", hash));
        System.out.println("Mauvais mot de passe : " + Securite.verifierMotDePasse("autre", hash));

        String code = Securite.genererCode();
        System.out.println("Code remis à la personne : " + code);
        System.out.println("Empreinte stockée en base : " + Securite.hacherCode(code));
        System.out.println("Même empreinte sans tirets, en minuscules : "
                + Securite.hacherCode(code.replace("-", "").toLowerCase()).equals(Securite.hacherCode(code)));
    }
}