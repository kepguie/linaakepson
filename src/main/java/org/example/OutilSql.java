package org.example;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;

// Petit outil pour interroger lina.db sans logiciel supplémentaire.
// Modifie REQUETES, lance la classe (flèche verte), lis le résultat dans la console Run.
public class OutilSql {


    private static final String[] REQUETES = {
            "UPDATE utilisateurs SET fonction_id = (SELECT id FROM fonctions WHERE nom = 'Employé') "
                    + "WHERE nom_complet = 'iris miss'",
            "SELECT u.nom_complet, f.nom AS fonction FROM utilisateurs u "
                    + "JOIN fonctions f ON f.id = u.fonction_id"
    };

    public static void main(String[] args) throws Exception {
        try (Connection c = BaseDeDonnees.connecter(); Statement s = c.createStatement()) {
            for (String sql : REQUETES) {
                System.out.println(">>> " + sql);
                if (s.execute(sql)) {
                    try (ResultSet rs = s.getResultSet()) {
                        afficher(rs);
                    }
                } else {
                    System.out.println(s.getUpdateCount() + " ligne(s) modifiée(s).");
                }
            }
        }
    }

    private static void afficher(ResultSet rs) throws Exception {
        ResultSetMetaData meta = rs.getMetaData();
        int colonnes = meta.getColumnCount();
        StringBuilder entete = new StringBuilder();
        for (int i = 1; i <= colonnes; i++) {
            entete.append(i > 1 ? " | " : "").append(meta.getColumnLabel(i));
        }
        System.out.println(entete);
        System.out.println("-".repeat(Math.max(entete.length(), 10)));
        int lignes = 0;
        while (rs.next()) {
            StringBuilder ligne = new StringBuilder();
            for (int i = 1; i <= colonnes; i++) {
                ligne.append(i > 1 ? " | " : "").append(rs.getString(i));
            }
            System.out.println(ligne);
            lignes++;
        }
        System.out.println(lignes + " ligne(s).");
    }
}