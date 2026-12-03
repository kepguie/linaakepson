package org.example;
import java.net.URLEncoder;
import java.nio.file.Files;
import java.nio.file.Path;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.staticfiles.Location;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.SecureRequestCustomizer;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.SslConnectionFactory;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.eclipse.jetty.http.HttpCookie;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.SQLException;

public class Serveur {

    private static final long DIX_MINUTES = 10 * 60 * 1000L;

    // 5 échecs par identifiant, 20 par adresse IP pour la connexion, 10 par IP pour l'inscription
    private static final LimiteEssais CONNEXION_COMPTE = new LimiteEssais(5, DIX_MINUTES);
    private static final LimiteEssais CONNEXION_IP = new LimiteEssais(20, DIX_MINUTES);
    private static final LimiteEssais INSCRIPTION_IP = new LimiteEssais(10, DIX_MINUTES);
    // 20 fichiers par utilisateur toutes les 10 minutes (on réutilise le même mécanisme de comptage)
    private static final LimiteEssais ENVOIS_FICHIERS = new LimiteEssais(20, DIX_MINUTES);

    private static String messageAttente(long secondes) {
        String duree;
        if (secondes < 60) {
            duree = secondes + (secondes > 1 ? " secondes" : " seconde");
        } else {
            long minutes = (secondes + 59) / 60;
            duree = minutes + (minutes > 1 ? " minutes" : " minute");
        }
        return "Trop de tentatives. Réessayez dans " + duree + ".";
    }

    // Renvoie l'utilisateur lié à la session en cours, ou null si personne n'est connecté
    private static Comptes.Utilisateur utilisateurConnecte(Context ctx) throws SQLException {
        Long id = ctx.sessionAttribute("utilisateur_id");
        return id == null ? null : Comptes.trouverParId(id);
    }

    // Comme utilisateurConnecte, mais répond « 401 » si personne n'est connecté
    private static Comptes.Utilisateur exigerConnexion(Context ctx) throws SQLException {
        Comptes.Utilisateur u = utilisateurConnecte(ctx);
        if (u == null) {
            ctx.status(401).result("Non connecté.");
        }
        return u;
    }

    // Réserve la route à l'administrateur (401 si non connecté, 403 sinon)
    private static boolean exigerAdmin(Context ctx) throws SQLException {
        Comptes.Utilisateur u = exigerConnexion(ctx);
        if (u == null) {
            return false;
        }
        if (!Administration.estAdmin(u)) {
            ctx.status(403).result("Accès réservé à l'administrateur.");
            return false;
        }
        return true;
    }

    // Protection contre les requêtes envoyées à l'insu de l'utilisateur depuis un autre site (CSRF)
    private static boolean exigerEnteteLina(Context ctx) {
        if (!"1".equals(ctx.header("X-LINA"))) {
            ctx.status(403).result("Requête refusée.");
            return false;
        }
        return true;
    }

    // Envoie une page du dossier « prive » (jamais mise en cache)
    private static void servirPagePrivee(Context ctx, String ressource) throws Exception {
        try (var flux = Serveur.class.getResourceAsStream(ressource)) {
            ctx.header("Cache-Control", "no-store");
            ctx.html(new String(flux.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    public static void main(String[] args) throws Exception {
        // Le mot de passe du certificat vient de l'environnement, jamais du code
        String motDePasseCertificat = System.getenv("LINA_P12_PASSWORD");
        if (motDePasseCertificat == null || motDePasseCertificat.isBlank()) {
            System.out.println("""
                ARRÊT : la variable d'environnement LINA_P12_PASSWORD est absente.
                Dans IntelliJ : Run > Edit Configurations > Environment variables.""");
            return;
        }

        BaseDeDonnees.initialiser();
        Administration.creerAdministrateurInitial();
        BaseDeDonnees.afficherFonctions();
        BaseDeDonnees.afficherSalons();

        Javalin.create(config -> {
            // Cookie de session : illisible par le JavaScript, jamais envoyé en HTTP simple,
            // jamais envoyé depuis un autre site
            config.jetty.modifyServletContextHandler(handler -> {
                var sessions = handler.getSessionHandler();
                if (sessions == null) {
                    System.out.println("ATTENTION : gestionnaire de sessions introuvable, cookie non durci.");
                    return;
                }
                sessions.setHttpOnly(true);
                sessions.setSecureRequestOnly(true);
                sessions.setSameSite(HttpCookie.SameSite.LAX);
            });

            // En-têtes de sécurité sur toutes les réponses
            config.routes.before(ctx -> {
                ctx.header("X-Content-Type-Options", "nosniff");
                ctx.header("X-Frame-Options", "DENY");
                ctx.header("Referrer-Policy", "no-referrer");
                ctx.header("Permissions-Policy", "camera=(self), microphone=(self), geolocation=()");
                ctx.header("Content-Security-Policy",
                        "default-src 'self'; script-src 'self' 'unsafe-inline'; "
                                + "style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; "
                                + "media-src 'self' blob:; connect-src 'self' wss: ws:; "
                                + "frame-ancestors 'none'; base-uri 'self'; form-action 'self'");
            });
            // HTTPS : un second connecteur Jetty sur le port 9443, avec le certificat lina.p12
            config.jetty.addConnector((server, httpConfig) -> {
                SslContextFactory.Server tls = new SslContextFactory.Server();
                tls.setKeyStorePath(Path.of("lina.p12").toAbsolutePath().toString());
                tls.setKeyStoreType("PKCS12");
                tls.setKeyStorePassword(motDePasseCertificat);

                HttpConfiguration httpsConfig = new HttpConfiguration(httpConfig);
                SecureRequestCustomizer securite = new SecureRequestCustomizer();
                securite.setSniHostCheck(false);   // on se connecte par adresse IP, sans nom de domaine
                httpsConfig.addCustomizer(securite);

                ServerConnector https = new ServerConnector(server,
                        new SslConnectionFactory(tls, "http/1.1"),
                        new HttpConnectionFactory(httpsConfig));
                https.setPort(9443);
                return https;
            });

            config.staticFiles.add("/public", Location.CLASSPATH);

            config.routes.get("/ping", ctx -> ctx.result("LINA fonctionne"));

            config.routes.post("/api/inscription", ctx -> {
                try {
                    String cleIp = ctx.ip();
                    long attente = INSCRIPTION_IP.secondesRestantes(cleIp);
                    if (attente > 0) {
                        ctx.header("Retry-After", String.valueOf(attente));
                        ctx.status(429).result(messageAttente(attente));
                        return;
                    }

                    Comptes.Resultat r = Comptes.inscrire(
                            ctx.formParam("code"),
                            ctx.formParam("nom_complet"),
                            ctx.formParam("identifiant"),
                            ctx.formParam("mot_de_passe"));
                    if (!r.ok()) {
                        INSCRIPTION_IP.enregistrerEchec(cleIp);
                    }
                    ctx.status(r.ok() ? 201 : 400).result(r.message());
                } catch (Exception e) {
                    e.printStackTrace();
                    ctx.status(500).result("Erreur du serveur. Réessayez plus tard.");
                }
            });

            config.routes.post("/api/connexion", ctx -> {
                try {
                    String identifiant = ctx.formParam("identifiant");
                    String cleCompte = (identifiant == null) ? "" : identifiant.trim().toLowerCase();
                    String cleIp = ctx.ip();

                    // Le blocage est vérifié AVANT de calculer le mot de passe
                    long attente = Math.max(CONNEXION_COMPTE.secondesRestantes(cleCompte),
                            CONNEXION_IP.secondesRestantes(cleIp));
                    if (attente > 0) {
                        ctx.header("Retry-After", String.valueOf(attente));
                        ctx.status(429).result(messageAttente(attente));
                        return;
                    }

                    Comptes.Utilisateur u = Comptes.connecter(identifiant, ctx.formParam("mot_de_passe"));
                    if (u == null) {
                        CONNEXION_COMPTE.enregistrerEchec(cleCompte);
                        CONNEXION_IP.enregistrerEchec(cleIp);
                        ctx.status(401).result("Identifiant ou mot de passe incorrect.");
                        return;
                    }

                    CONNEXION_COMPTE.reinitialiser(cleCompte);   // un succès efface le compteur du compte
                    // Nouvel identifiant de session à chaque connexion : un identifiant volé ou imposé
                    // avant la connexion ne vaut plus rien
                    var requete = ctx.req();
                    requete.getSession(true);
                    requete.changeSessionId();
                    ctx.sessionAttribute("utilisateur_id", u.id());
                    ctx.status(200).result("Connexion réussie.");
                } catch (Exception e) {
                    e.printStackTrace();
                    ctx.status(500).result("Erreur du serveur. Réessayez plus tard.");
                }
            });

            config.routes.get("/api/moi", ctx -> {
                Comptes.Utilisateur u = exigerConnexion(ctx);
                if (u == null) {
                    return;
                }
                ctx.json(u);
            });

            config.routes.post("/api/deconnexion", ctx -> {
                var session = ctx.req().getSession(false);
                if (session != null) {
                    session.invalidate();   // détruit la session côté serveur, pas seulement l'attribut
                }
                ctx.result("Déconnecté.");
            });

            config.routes.get("/api/salons", ctx -> {
                Comptes.Utilisateur u = exigerConnexion(ctx);
                if (u == null) {
                    return;
                }
                ctx.json(Salons.listerPour(u));
            });

            config.routes.get("/api/salons/{id}/messages", ctx -> {
                Comptes.Utilisateur u = exigerConnexion(ctx);
                if (u == null) {
                    return;
                }
                try {
                    long salonId = Long.parseLong(ctx.pathParam("id"));
                    ctx.json(Messages.historique(u, salonId, 50));
                } catch (NumberFormatException | SecurityException e) {
                    ctx.status(404).result("Salon introuvable.");
                }
            });

            config.routes.post("/api/ticket", ctx -> {
                Comptes.Utilisateur u = exigerConnexion(ctx);
                if (u == null) {
                    return;
                }
                ctx.header("Cache-Control", "no-store");
                ctx.result(Tickets.creer(u.id()));
            });

            config.routes.ws("/ws", TempsReel::configurer);
            // --- Fichiers ---

            config.routes.post("/api/salons/{id}/fichiers", ctx -> {
                Comptes.Utilisateur u = exigerConnexion(ctx);
                if (u == null || !exigerEnteteLina(ctx)) {
                    return;
                }
                long salonId;
                try {
                    salonId = Long.parseLong(ctx.pathParam("id"));
                } catch (NumberFormatException e) {
                    ctx.status(404).result("Salon introuvable.");
                    return;
                }

                String erreurDroit = Messages.verifierEcriture(u, salonId);
                if (erreurDroit != null) {
                    ctx.status(erreurDroit.startsWith("Salon") ? 404 : 403).result(erreurDroit);
                    return;
                }

                String cle = String.valueOf(u.id());
                long attente = ENVOIS_FICHIERS.secondesRestantes(cle);
                if (attente > 0) {
                    ctx.header("Retry-After", String.valueOf(attente));
                    ctx.status(429).result(messageAttente(attente));
                    return;
                }

                // Refus rapide d'un fichier annoncé comme trop gros, avant de lire la requête
                String annonce = ctx.header("Content-Length");
                if (annonce != null) {
                    try {
                        if (Long.parseLong(annonce) > Fichiers.TAILLE_MAX + 1_048_576) {
                            ctx.status(413).result("Fichier trop volumineux (25 Mo maximum).");
                            return;
                        }
                    } catch (NumberFormatException ignore) {
                        // en-tête illisible : le contrôle pendant l'écriture s'applique quand même
                    }
                }

                var recus = ctx.uploadedFiles("fichier");
                if (recus.isEmpty()) {
                    ctx.status(400).result("Aucun fichier reçu.");
                    return;
                }
                var recu = recus.get(0);
                String nom = Fichiers.nettoyerNom(recu.filename());
                if (Fichiers.extensionInterdite(nom)) {
                    ctx.status(400).result("Ce type de fichier n'est pas autorisé.");
                    return;
                }

                Fichiers.Stocke stocke;
                try (var flux = recu.content()) {
                    stocke = Fichiers.stocker(flux);
                }
                if (stocke == null) {
                    ctx.status(413).result("Fichier trop volumineux (25 Mo maximum).");
                    return;
                }
                if (stocke.taille() == 0) {
                    Fichiers.supprimer(stocke.nomStockage());
                    ctx.status(400).result("Fichier vide.");
                    return;
                }

                try {
                    Messages.Envoi envoi = Messages.envoyerFichier(u, salonId, nom, stocke);
                    if (!envoi.ok()) {
                        Fichiers.supprimer(stocke.nomStockage());
                        ctx.status(403).result(envoi.erreur());
                        return;
                    }
                    ENVOIS_FICHIERS.enregistrerEchec(cle);   // compte cet envoi
                    TempsReel.diffuser(envoi.message());
                    ctx.status(201).result("Fichier envoyé.");
                } catch (SQLException e) {
                    Fichiers.supprimer(stocke.nomStockage());   // pas de fichier orphelin sur le disque
                    throw e;
                }
            });

            config.routes.get("/api/fichiers/{id}", ctx -> {
                Comptes.Utilisateur u = exigerConnexion(ctx);
                if (u == null) {
                    return;
                }
                try {
                    Fichiers.Fichier f = Fichiers.trouver(Long.parseLong(ctx.pathParam("id")));
                    Salons.Salon salon = (f == null) ? null : Salons.trouver(f.salonId());
                    Path chemin = (f == null) ? null : Fichiers.chemin(f.nomStockage());
                    // Même réponse pour « n'existe pas » et « vous n'avez pas le droit de le voir »
                    if (f == null || salon == null || !Salons.peutLire(u, salon)
                            || chemin == null || !Files.exists(chemin)) {
                        ctx.status(404).result("Fichier introuvable.");
                        return;
                    }
                    String nomEncode = URLEncoder.encode(f.nomOriginal(), StandardCharsets.UTF_8)
                            .replace("+", "%20");
                    ctx.header("Content-Disposition", "attachment; filename*=UTF-8''" + nomEncode);
                    ctx.header("X-Content-Type-Options", "nosniff");
                    ctx.header("Cache-Control", "private, no-store");
                    ctx.contentType("application/octet-stream");
                    ctx.result(Files.newInputStream(chemin));
                } catch (NumberFormatException e) {
                    ctx.status(404).result("Fichier introuvable.");
                }
            });
            config.routes.delete("/api/messages/{id}", ctx -> {
                Comptes.Utilisateur u = exigerConnexion(ctx);
                if (u == null || !exigerEnteteLina(ctx)) {
                    return;
                }
                long id;
                try {
                    id = Long.parseLong(ctx.pathParam("id"));
                } catch (NumberFormatException e) {
                    ctx.status(404).result("Message introuvable.");
                    return;
                }
                Messages.Suppression r = Messages.supprimer(u, id);
                if (!r.ok()) {
                    ctx.status(r.statut()).result(r.message());
                    return;
                }
                TempsReel.diffuserSuppression(id, r.salonId());
                ctx.result(r.message());
            });
            config.routes.get("/api/salons/{id}/membres", ctx -> {
                Comptes.Utilisateur u = exigerConnexion(ctx);
                if (u == null) {
                    return;
                }
                try {
                    Salons.Salon salon = Salons.trouver(Long.parseLong(ctx.pathParam("id")));
                    if (salon == null || !Salons.peutLire(u, salon)) {
                        ctx.status(404).result("Salon introuvable.");
                        return;
                    }
                    ctx.json(Salons.membres(salon, u.id()));
                } catch (NumberFormatException e) {
                    ctx.status(404).result("Salon introuvable.");
                }
            });
            // --- Collègues et conversations privées ---

            config.routes.get("/api/collegues", ctx -> {
                Comptes.Utilisateur u = exigerConnexion(ctx);
                if (u == null) {
                    return;
                }
                ctx.json(Conversations.collegues(u));
            });

            config.routes.post("/api/conversations/{id}", ctx -> {
                Comptes.Utilisateur u = exigerConnexion(ctx);
                if (u == null || !exigerEnteteLina(ctx)) {
                    return;
                }
                try {
                    Conversations.Collegue collegue =
                            Conversations.ouvrir(u, Long.parseLong(ctx.pathParam("id")));
                    if (collegue == null) {
                        ctx.status(404).result("Collègue introuvable.");
                        return;
                    }
                    ctx.json(collegue);
                } catch (NumberFormatException e) {
                    ctx.status(404).result("Collègue introuvable.");
                }
            });

            // --- Administration : codes d'accès ---

            config.routes.get("/api/admin/options", ctx -> {
                if (!exigerAdmin(ctx)) {
                    return;
                }
                ctx.json(Administration.options());
            });

            config.routes.get("/api/admin/codes", ctx -> {
                if (!exigerAdmin(ctx)) {
                    return;
                }
                ctx.json(Administration.listerCodes());
            });

            config.routes.post("/api/admin/codes", ctx -> {
                if (!exigerAdmin(ctx) || !exigerEnteteLina(ctx)) {
                    return;
                }
                String fonction = ctx.formParam("fonction");
                String service = ctx.formParam("service");
                Administration.Options options = Administration.options();
                if (fonction == null || service == null
                        || !options.fonctions().contains(fonction)
                        || !options.services().contains(service)) {
                    ctx.status(400).result("Fonction ou service inconnu.");
                    return;
                }
                ctx.status(201).result(Comptes.creerCode(fonction, service));
            });

            config.routes.delete("/api/admin/codes/{id}", ctx -> {
                if (!exigerAdmin(ctx) || !exigerEnteteLina(ctx)) {
                    return;
                }
                try {
                    long id = Long.parseLong(ctx.pathParam("id"));
                    if (Administration.supprimerCodeInutilise(id)) {
                        ctx.result("Code supprimé.");
                    } else {
                        ctx.status(404).result("Code introuvable ou déjà utilisé.");
                    }
                } catch (NumberFormatException e) {
                    ctx.status(404).result("Code introuvable ou déjà utilisé.");
                }
            });

            // Page d'administration : réservée à l'administrateur
            config.routes.get("/admin", ctx -> {
                Comptes.Utilisateur u = utilisateurConnecte(ctx);
                if (u == null) {
                    ctx.redirect("/");
                    return;
                }
                if (!Administration.estAdmin(u)) {
                    ctx.redirect("/chat");
                    return;
                }
                servirPagePrivee(ctx, "/prive/admin.html");
            });

            // Page de discussion : réservée aux personnes connectées
            config.routes.get("/chat", ctx -> {
                if (utilisateurConnecte(ctx) == null) {
                    ctx.redirect("/");
                    return;
                }
                servirPagePrivee(ctx, "/prive/chat.html");
            });
        }).start("127.0.0.1", 9090);
    }
}