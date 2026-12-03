package org.example;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

public class BaseDeDonnees {

    private static final String URL = "jdbc:sqlite:lina.db";

    public static Connection connecter() throws SQLException {
        Connection connexion = DriverManager.getConnection(URL);
        try (Statement s = connexion.createStatement()) {
            s.execute("PRAGMA foreign_keys = ON");
            s.execute("PRAGMA busy_timeout = 5000");
        }
        return connexion;
    }

    public static void initialiser() throws SQLException {
        try (Connection c = connecter(); Statement s = c.createStatement()) {

            s.execute("""
                CREATE TABLE IF NOT EXISTS fonctions (
                    id      INTEGER PRIMARY KEY AUTOINCREMENT,
                    nom     TEXT NOT NULL UNIQUE,
                    niveau  INTEGER NOT NULL
                )""");

            s.execute("""
                CREATE TABLE IF NOT EXISTS services (
                    id   INTEGER PRIMARY KEY AUTOINCREMENT,
                    nom  TEXT NOT NULL UNIQUE
                )""");

            // service_id vide (NULL) = salon ouvert à tous les services
            s.execute("""
                CREATE TABLE IF NOT EXISTS salons (
                    id                    INTEGER PRIMARY KEY AUTOINCREMENT,
                    nom                   TEXT NOT NULL UNIQUE,
                    service_id            INTEGER,
                    niveau_min_ecriture   INTEGER NOT NULL DEFAULT 1,
                    FOREIGN KEY (service_id) REFERENCES services(id)
                )""");

            s.execute("""
                CREATE TABLE IF NOT EXISTS codes_acces (
                    id                INTEGER PRIMARY KEY AUTOINCREMENT,
                    code_hash         TEXT NOT NULL UNIQUE,
                    fonction_id       INTEGER NOT NULL,
                    service_id        INTEGER NOT NULL,
                    utilise           INTEGER NOT NULL DEFAULT 0,
                    date_creation     TEXT DEFAULT CURRENT_TIMESTAMP,
                    date_utilisation  TEXT,
                    FOREIGN KEY (fonction_id) REFERENCES fonctions(id),
                    FOREIGN KEY (service_id)  REFERENCES services(id)
                )""");

            s.execute("""
                CREATE TABLE IF NOT EXISTS utilisateurs (
                    id                 INTEGER PRIMARY KEY AUTOINCREMENT,
                    nom_complet        TEXT NOT NULL,
                    nom_utilisateur    TEXT NOT NULL UNIQUE,
                    mot_de_passe_hash  TEXT NOT NULL,
                    fonction_id        INTEGER NOT NULL,
                    service_id         INTEGER NOT NULL,
                    code_id            INTEGER NOT NULL UNIQUE,
                    date_creation      TEXT DEFAULT CURRENT_TIMESTAMP,
                    FOREIGN KEY (fonction_id) REFERENCES fonctions(id),
                    FOREIGN KEY (service_id)  REFERENCES services(id),
                    FOREIGN KEY (code_id)     REFERENCES codes_acces(id)
                )""");
            s.execute("""
                CREATE TABLE IF NOT EXISTS messages (
                    id              INTEGER PRIMARY KEY AUTOINCREMENT,
                    salon_id        INTEGER NOT NULL,
                    utilisateur_id  INTEGER NOT NULL,
                    contenu         TEXT NOT NULL,
                    date_envoi      TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    FOREIGN KEY (salon_id)       REFERENCES salons(id),
                    FOREIGN KEY (utilisateur_id) REFERENCES utilisateurs(id)
                )""");

            // Un index accélère « les derniers messages de tel salon », la requête la plus fréquente
            s.execute("CREATE INDEX IF NOT EXISTS idx_messages_salon ON messages (salon_id, id)");
            s.execute("""
                CREATE TABLE IF NOT EXISTS fichiers (
                    id            INTEGER PRIMARY KEY AUTOINCREMENT,
                    message_id    INTEGER NOT NULL UNIQUE,
                    nom_original  TEXT NOT NULL,
                    nom_stockage  TEXT NOT NULL UNIQUE,
                    taille        INTEGER NOT NULL,
                    FOREIGN KEY (message_id) REFERENCES messages(id)
                )""");
            s.execute("""
                CREATE TABLE IF NOT EXISTS suppressions (
                    message_id        INTEGER PRIMARY KEY,
                    supprime_par      INTEGER NOT NULL,
                    date_suppression  TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    FOREIGN KEY (message_id)   REFERENCES messages(id),
                    FOREIGN KEY (supprime_par) REFERENCES utilisateurs(id)
                )""");
            s.execute("""
                CREATE TABLE IF NOT EXISTS conversations_privees (
                    salon_id       INTEGER PRIMARY KEY,
                    utilisateur_a  INTEGER NOT NULL,
                    utilisateur_b  INTEGER NOT NULL,
                    UNIQUE (utilisateur_a, utilisateur_b),
                    CHECK (utilisateur_a < utilisateur_b),
                    FOREIGN KEY (salon_id)      REFERENCES salons(id),
                    FOREIGN KEY (utilisateur_a) REFERENCES utilisateurs(id),
                    FOREIGN KEY (utilisateur_b) REFERENCES utilisateurs(id)
                )""");
            s.execute("""
                CREATE TABLE IF NOT EXISTS mentions (
                    message_id      INTEGER NOT NULL,
                    utilisateur_id  INTEGER NOT NULL,
                    PRIMARY KEY (message_id, utilisateur_id),
                    FOREIGN KEY (message_id)     REFERENCES messages(id),
                    FOREIGN KEY (utilisateur_id) REFERENCES utilisateurs(id)
                )""");

            s.execute("""
                INSERT OR IGNORE INTO fonctions (nom, niveau) VALUES
                    ('Administrateur', 5),
                    ('Directeur', 4),
                    ('Chef de service', 3),
                    ('Technicien', 2),
                    ('Employé', 1)""");

            s.execute("""
                INSERT OR IGNORE INTO services (nom) VALUES
                    ('Direction'),
                    ('Technique'),
                    ('Commercial'),
                    ('Comptabilité'),
                    ('Informatique')""");

            s.execute("""
                INSERT OR IGNORE INTO salons (nom, service_id, niveau_min_ecriture) VALUES
                    ('Général', NULL, 3),
                    ('Direction',    (SELECT id FROM services WHERE nom = 'Direction'),    1),
                    ('Technique',    (SELECT id FROM services WHERE nom = 'Technique'),    1),
                    ('Commercial',   (SELECT id FROM services WHERE nom = 'Commercial'),   1),
                    ('Comptabilité', (SELECT id FROM services WHERE nom = 'Comptabilité'), 1),
                    ('Informatique', (SELECT id FROM services WHERE nom = 'Informatique'), 1)""");
        }
    }

    public static void afficherFonctions() throws SQLException {
        try (Connection c = connecter();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT id, nom, niveau FROM fonctions ORDER BY niveau DESC")) {
            while (rs.next()) {
                System.out.println(rs.getInt("id") + " | " + rs.getString("nom")
                        + " | niveau " + rs.getInt("niveau"));
            }
        }
    }

    public static void afficherSalons() throws SQLException {
        try (Connection c = connecter();
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("""
                SELECT sa.nom AS salon,
                       COALESCE(se.nom, 'tous les services') AS service,
                       sa.niveau_min_ecriture AS niveau
                FROM salons sa
                LEFT JOIN services se ON se.id = sa.service_id
                ORDER BY sa.id""")) {
            while (rs.next()) {
                System.out.println(rs.getString("salon") + " | " + rs.getString("service")
                        + " | écriture dès niveau " + rs.getInt("niveau"));
            }
        }
    }

}