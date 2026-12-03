"use strict";

const elAppli = document.getElementById("appli");
const elListe = document.getElementById("liste-salons");
const elListeCollegues = document.getElementById("liste-collegues");
const elRecherche = document.getElementById("recherche-collegues");
const elMessages = document.getElementById("messages");
const elTitre = document.getElementById("titre-salon");
const elSousTitre = document.getElementById("sous-titre-salon");
const elChamp = document.getElementById("champ-message");
const elEnvoyer = document.getElementById("envoyer");
const elErreur = document.getElementById("erreur-saisie");
const elSuggestions = document.getElementById("suggestions");
const elStatut = document.getElementById("statut");
const elStatutTexte = document.getElementById("statut-texte");
const elJoindre = document.getElementById("joindre");
const elFichier = document.getElementById("champ-fichier");
const TAILLE_MAX_FICHIER = 25 * 1024 * 1024;   // 25 Mo, comme sur le serveur

let moi = null;                         // l'utilisateur connecté
let salons = [];                        // salons ordinaires : [{id, nom, service, peutEcrire}]
let collegues = [];                     // [{id, nomComplet, fonction, service, salonId, enLigne}]
const prives = new Map();               // numéro de conversation privée -> collègue
let filtre = "";                        // texte de la recherche de collègues
let salonActuel = null;
const messagesParSalon = new Map();     // numéro de salon ou de conversation -> liste de messages
const nonLus = new Map();               // numéro de salon ou de conversation -> messages non lus
const mentionsNonLues = new Map();      // numéro de salon ou de conversation -> fois où l'on a été tagué
let membres = [];                       // personnes que l'on peut taguer dans le salon ouvert
const mentionsEnCours = new Map();      // tags choisis dans le message en cours de rédaction : id -> nom
let suggestions = [];                   // propositions affichées sous la saisie
let indexSuggestion = 0;
let ws = null;
let delaiReconnexion = 1000;
let deconnexionVoulue = false;

/* ---------- Outils ---------- */

function initiales(nom) {
  return nom.split(/\s+/).filter(Boolean).slice(0, 2)
    .map(function (mot) { return mot[0].toUpperCase(); }).join("");
}

// Le serveur envoie des dates en UTC ("2026-11-10 04:42:11") : on les affiche à l'heure locale
function formaterDate(dateServeur) {
  const d = new Date(dateServeur.replace(" ", "T") + "Z");
  const heure = d.toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit" });
  if (d.toDateString() === new Date().toDateString()) {
    return heure;
  }
  return d.toLocaleDateString("fr-FR", { day: "numeric", month: "short" }) + " " + heure;
}

function definirStatut(texte, etat) {
  elStatutTexte.textContent = texte;
  elStatut.className = "statut " + etat;
}

function afficherErreur(texte) {
  elErreur.textContent = texte;
}

function wsOuverte() {
  return ws !== null && ws.readyState === WebSocket.OPEN;
}

function creerPastille(nombre) {
  const pastille = document.createElement("span");
  pastille.className = "pastille";
  pastille.textContent = nombre > 99 ? "99+" : String(nombre);
  return pastille;
}

function creerPastilleMention() {
  const pastille = document.createElement("span");
  pastille.className = "pastille pastille-mention";
  pastille.textContent = "@";
  pastille.title = "Vous avez été mentionné";
  return pastille;
}

function echapperRegex(texte) {
  return texte.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

/* ---------- Salons et conversations privées ---------- */

// Une conversation privée se présente comme un salon où l'on peut toujours écrire
function salonPrive(c) {
  return { id: c.salonId, nom: c.nomComplet, service: null, peutEcrire: true, prive: true, collegue: c };
}

function salonParId(id) {
  const ordinaire = salons.find(function (s) { return s.id === id; });
  if (ordinaire) {
    return ordinaire;
  }
  const c = prives.get(id);
  return c ? salonPrive(c) : null;
}

function ajouterIndicateurs(bouton, salonId) {
  if ((mentionsNonLues.get(salonId) || 0) > 0) {
    bouton.append(creerPastilleMention());
  }
  const n = nonLus.get(salonId) || 0;
  if (n > 0) {
    bouton.append(creerPastille(n));
  }
}

function afficherListe() {
  elListe.replaceChildren();
  salons.forEach(function (salon) {
    const li = document.createElement("li");
    const bouton = document.createElement("button");
    bouton.type = "button";
    bouton.className = "salon" + (salonActuel && salonActuel.id === salon.id ? " actif" : "");
    bouton.addEventListener("click", function () { ouvrirSalon(salon.id); });

    const icone = document.createElement("span");
    icone.className = "salon-icone";
    icone.textContent = salon.nom[0].toUpperCase();

    const texte = document.createElement("span");
    texte.className = "salon-texte";
    const nom = document.createElement("span");
    nom.className = "salon-nom";
    nom.textContent = salon.nom;
    const detail = document.createElement("span");
    detail.className = "salon-detail";
    detail.textContent = salon.service ? "Service " + salon.service : "Tous les services";
    texte.append(nom, detail);

    bouton.append(icone, texte);

    if (!salon.peutEcrire) {
      const lecture = document.createElement("span");
      lecture.className = "lecture";
      lecture.textContent = "Lecture seule";
      bouton.append(lecture);
    }
    ajouterIndicateurs(bouton, salon.id);

    li.append(bouton);
    elListe.append(li);
  });
}

function afficherCollegues() {
  elListeCollegues.replaceChildren();
  const visibles = collegues.filter(function (c) {
    return c.nomComplet.toLowerCase().includes(filtre);
  });

  if (visibles.length === 0) {
    const vide = document.createElement("li");
    vide.className = "vide-liste";
    vide.textContent = collegues.length === 0 ? "Aucun autre employé pour le moment." : "Aucun résultat.";
    elListeCollegues.append(vide);
    return;
  }

  visibles.forEach(function (c) {
    const li = document.createElement("li");
    const bouton = document.createElement("button");
    bouton.type = "button";
    bouton.className = "salon" + (salonActuel && c.salonId !== null && salonActuel.id === c.salonId ? " actif" : "");
    bouton.addEventListener("click", function () { ouvrirConversation(c); });

    const icone = document.createElement("span");
    icone.className = "salon-icone";
    icone.textContent = initiales(c.nomComplet);
    const presence = document.createElement("span");
    presence.className = "presence" + (c.enLigne ? " en-ligne" : "");
    presence.title = c.enLigne ? "En ligne" : "Hors ligne";
    icone.append(presence);

    const texte = document.createElement("span");
    texte.className = "salon-texte";
    const nom = document.createElement("span");
    nom.className = "salon-nom";
    nom.textContent = c.nomComplet;
    const detail = document.createElement("span");
    detail.className = "salon-detail";
    detail.textContent = c.fonction + " · " + c.service;
    texte.append(nom, detail);

    bouton.append(icone, texte);
    if (c.salonId !== null) {
      ajouterIndicateurs(bouton, c.salonId);
    }

    li.append(bouton);
    elListeCollegues.append(li);
  });
}

async function rechargerCollegues() {
  try {
    const reponse = await fetch("/api/collegues");
    if (!reponse.ok) {
      return;
    }
    collegues = await reponse.json();
    prives.clear();
    collegues.forEach(function (c) {
      if (c.salonId !== null) {
        prives.set(c.salonId, c);
      }
    });
    afficherCollegues();
  } catch (erreur) {
    // la liste reste telle quelle ; elle sera rechargée à la prochaine reconnexion
  }
}

// Un clic sur un collègue : on ouvre la conversation, en la créant au premier clic si besoin
async function ouvrirConversation(c) {
  if (c.salonId === null) {
    try {
      const reponse = await fetch("/api/conversations/" + c.id, {
        method: "POST",
        headers: { "X-LINA": "1" }
      });
      if (reponse.status === 401) {
        window.location.href = "/";
        return;
      }
      if (!reponse.ok) {
        afficherErreur(await reponse.text());
        return;
      }
      const ouverte = await reponse.json();
      c.salonId = ouverte.salonId;
      prives.set(c.salonId, c);
    } catch (erreur) {
      afficherErreur("Impossible de joindre le serveur.");
      return;
    }
  }
  ouvrirSalon(c.salonId);
}

/* ---------- Messages ---------- */

function formaterTaille(octets) {
  if (octets < 1024) {
    return octets + " o";
  }
  if (octets < 1024 * 1024) {
    return Math.round(octets / 1024) + " Ko";
  }
  return (octets / (1024 * 1024)).toFixed(1) + " Mo";
}

// Un fichier s'affiche comme une petite carte qui télécharge au clic
function creerCarteFichier(m) {
  const carte = document.createElement("a");
  carte.className = "fichier";
  carte.href = "/api/fichiers/" + m.fichierId;
  carte.setAttribute("download", m.fichierNom);

  const icone = document.createElement("span");
  icone.className = "fichier-icone";
  icone.textContent = "📄";

  const infos = document.createElement("span");
  infos.className = "fichier-infos";
  const nom = document.createElement("span");
  nom.className = "fichier-nom";
  nom.textContent = m.fichierNom;
  const taille = document.createElement("span");
  taille.className = "fichier-taille";
  taille.textContent = formaterTaille(m.fichierTaille) + " · Télécharger";
  infos.append(nom, taille);

  carte.append(icone, infos);
  return carte;
}

function estMentionne(m) {
  return (m.mentions || []).some(function (x) { return x.id === moi.id; });
}

// Le texte du message, avec les « @nom » des personnes taguées mis en évidence.
// Tout passe par textContent / noeuds de texte : rien n'est jamais interprété comme du HTML.
function creerContenuTexte(m) {
  const conteneur = document.createElement("div");
  conteneur.className = "contenu";
  const noms = (m.mentions || []).map(function (x) { return "@" + x.nom; })
    .sort(function (a, b) { return b.length - a.length; });
  if (noms.length === 0) {
    conteneur.textContent = m.contenu;
    return conteneur;
  }
  const motif = new RegExp("(" + noms.map(echapperRegex).join("|") + ")", "g");
  m.contenu.split(motif).forEach(function (morceau) {
    if (morceau === "") {
      return;
    }
    if (noms.includes(morceau)) {
      const span = document.createElement("span");
      span.className = "mention";
      span.textContent = morceau;
      conteneur.append(span);
    } else {
      conteneur.append(document.createTextNode(morceau));
    }
  });
  return conteneur;
}

// Même règle que le serveur, qui revérifie de toute façon.
// Dans un salon : l'auteur, ou un modérateur (chef de service et plus). En privé : l'auteur seulement.
function peutSupprimer(m) {
  if (!salonActuel) {
    return false;
  }
  if (m.auteurId === moi.id) {
    return true;
  }
  return !salonActuel.prive && moi.niveau >= 3 && salonActuel.peutEcrire;
}

function creerBulle(m) {
  const mentionneMoi = !m.supprime && m.auteurId !== moi.id && estMentionne(m);
  const bulle = document.createElement("div");
  bulle.className = "message" + (m.auteurId === moi.id ? " moi" : "")
    + (m.supprime ? " supprime" : "") + (mentionneMoi ? " mentionne-moi" : "");

  const entete = document.createElement("div");
  entete.className = "message-entete";
  const auteur = document.createElement("span");
  auteur.className = "auteur";
  auteur.textContent = m.auteur;
  const heure = document.createElement("span");
  heure.className = "heure";
  heure.textContent = formaterDate(m.date);
  entete.append(auteur, heure);

  if (!m.supprime && peutSupprimer(m)) {
    const bouton = document.createElement("button");
    bouton.type = "button";
    bouton.className = "supprimer-message";
    bouton.title = "Supprimer";
    bouton.setAttribute("aria-label", "Supprimer ce message");
    bouton.textContent = "🗑";
    bouton.addEventListener("click", function () { supprimerMessage(m); });
    entete.append(bouton);
  }

  let contenu;
  if (m.supprime) {
    contenu = document.createElement("div");
    contenu.className = "contenu";
    contenu.textContent = "Ce message a été supprimé.";
  } else if (m.fichierId !== null && m.fichierId !== undefined) {
    contenu = creerCarteFichier(m);
  } else {
    contenu = creerContenuTexte(m);
  }

  bulle.append(entete, contenu);
  return bulle;
}

async function supprimerMessage(m) {
  const estFichier = m.fichierId !== null && m.fichierId !== undefined;
  const question = estFichier
    ? "Supprimer ce fichier ? Il sera effacé pour tout le monde."
    : "Supprimer ce message ? Il sera effacé pour tout le monde.";
  if (!confirm(question)) {
    return;
  }
  afficherErreur("");
  try {
    const reponse = await fetch("/api/messages/" + m.id, {
      method: "DELETE",
      headers: { "X-LINA": "1" }
    });
    if (reponse.status === 401) {
      window.location.href = "/";
      return;
    }
    if (!reponse.ok) {
      afficherErreur(await reponse.text());
      return;
    }
    marquerSupprime(m.id, m.salonId);
  } catch (erreur) {
    afficherErreur("Impossible de joindre le serveur.");
  }
}

// Remplace le message par sa version « supprimée », sans recharger la conversation
function marquerSupprime(messageId, salonId) {
  const liste = messagesParSalon.get(salonId);
  if (!liste) {
    return;
  }
  const m = liste.find(function (x) { return x.id === messageId; });
  if (!m) {
    return;
  }
  m.supprime = true;
  m.contenu = "";
  m.fichierId = null;
  m.fichierNom = null;
  m.fichierTaille = null;
  m.mentions = [];
  if (salonActuel && salonActuel.id === salonId) {
    afficherMessages(false);
  }
}

function afficherMessages(forcerBas) {
  if (!salonActuel) {
    return;
  }
  const enBas = elMessages.scrollHeight - elMessages.scrollTop - elMessages.clientHeight < 80;
  const liste = messagesParSalon.get(salonActuel.id) || [];

  elMessages.replaceChildren();
  if (liste.length === 0) {
    const vide = document.createElement("p");
    vide.className = "vide";
    vide.textContent = salonActuel.prive
      ? "Aucun message. Écrivez le premier à " + salonActuel.nom + "."
      : "Aucun message pour le moment.";
    elMessages.append(vide);
  } else {
    liste.forEach(function (m) { elMessages.append(creerBulle(m)); });
  }
  if (forcerBas || enBas) {
    elMessages.scrollTop = elMessages.scrollHeight;
  }
}

function majSaisie() {
  const peutEcrire = salonActuel !== null && salonActuel.peutEcrire && wsOuverte();
  elChamp.disabled = !peutEcrire;
  elEnvoyer.disabled = !peutEcrire;
  elJoindre.disabled = !peutEcrire;
  if (salonActuel === null) {
    elChamp.placeholder = "Choisissez d’abord une conversation";
  } else if (!salonActuel.peutEcrire) {
    elChamp.placeholder = "Ce salon est en lecture seule pour vous";
  } else if (!wsOuverte()) {
    elChamp.placeholder = "Reconnexion en cours…";
    } else {
      elChamp.placeholder = "Écrire un message… (@ pour mentionner)";
    }
    if (typeof majBoutonsAppel === "function") {
      majBoutonsAppel();
    }
  }

// Les personnes que l'on peut taguer ici : celles qui peuvent lire ce salon
async function chargerMembres(id) {
  try {
    const reponse = await fetch("/api/salons/" + id + "/membres");
    if (!reponse.ok) {
      return;
    }
    const liste = await reponse.json();
    if (salonActuel && salonActuel.id === id) {
      membres = liste;
    }
  } catch (erreur) {
    // sans conséquence : seules les suggestions de tags sont indisponibles
  }
}

async function ouvrirSalon(id) {
  const salon = salonParId(id);
  if (!salon) {
    return;
  }
  salonActuel = salon;
  nonLus.delete(id);
  mentionsNonLues.delete(id);
  membres = [];
  mentionsEnCours.clear();
  fermerSuggestions();
  messagesParSalon.set(id, []);   // les messages qui arrivent pendant le chargement s'y accumulent
  afficherErreur("");

  elTitre.textContent = salon.nom;
  if (salon.prive) {
    elSousTitre.textContent = "Conversation privée · " + salon.collegue.fonction + " · " + salon.collegue.service;
  } else {
    elSousTitre.textContent = (salon.service ? "Service " + salon.service : "Tous les services")
      + (salon.peutEcrire ? "" : " · lecture seule");
  }
  elAppli.classList.add("conversation-ouverte");
  afficherListe();
  afficherCollegues();
  majSaisie();

  try {
    const reponse = await fetch("/api/salons/" + id + "/messages");
    if (reponse.status === 401) {
      window.location.href = "/";
      return;
    }
    if (!reponse.ok) {
      afficherErreur("Impossible de charger cette conversation.");
      return;
    }
    const historique = await reponse.json();
    const arrives = messagesParSalon.get(id) || [];
    const ids = new Set(historique.map(function (m) { return m.id; }));
    messagesParSalon.set(id, historique.concat(arrives.filter(function (m) { return !ids.has(m.id); })));
  } catch (erreur) {
    afficherErreur("Impossible de joindre le serveur.");
    return;
  }

  if (salonActuel && salonActuel.id === id) {
    afficherMessages(true);
    chargerMembres(id);
    if (salon.peutEcrire && wsOuverte() && window.matchMedia("(min-width: 801px)").matches) {
      elChamp.focus();
    }
  }
}

function recevoirMessage(m) {
  if (!salonParId(m.salonId)) {
    // Salon inconnu : c'est une conversation privée qu'un collègue vient d'ouvrir avec nous
    rechargerCollegues().then(function () {
      if (salonParId(m.salonId)) {
        recevoirMessage(m);
      }
    });
    return;
  }
  const liste = messagesParSalon.get(m.salonId);
  if (liste) {
    if (liste.some(function (x) { return x.id === m.id; })) {
      return;   // déjà affiché
    }
    liste.push(m);
  }
  if (salonActuel && salonActuel.id === m.salonId) {
    afficherMessages(m.auteurId === moi.id);
  } else {
    nonLus.set(m.salonId, (nonLus.get(m.salonId) || 0) + 1);
    if (m.auteurId !== moi.id && estMentionne(m)) {
      mentionsNonLues.set(m.salonId, (mentionsNonLues.get(m.salonId) || 0) + 1);
    }
    afficherListe();
    afficherCollegues();
  }
}

function majPresence(utilisateurId, enLigne) {
  const c = collegues.find(function (x) { return x.id === utilisateurId; });
  if (c) {
    c.enLigne = enLigne;
    afficherCollegues();
  }
}

/* ---------- Temps réel ---------- */

function replanifier() {
  setTimeout(connecterWebSocket, delaiReconnexion);
  delaiReconnexion = Math.min(delaiReconnexion * 2, 15000);
}

async function connecterWebSocket() {
  if (deconnexionVoulue) {
    return;
  }
  definirStatut("Connexion…", "attente");

  let ticket;
  try {
    const reponse = await fetch("/api/ticket", { method: "POST" });
    if (reponse.status === 401) {
      window.location.href = "/";   // session perdue (par exemple serveur redémarré)
      return;
    }
    ticket = await reponse.text();
  } catch (erreur) {
    definirStatut("Reconnexion…", "attente");
    replanifier();
    return;
  }

  const protocole = location.protocol === "https:" ? "wss://" : "ws://";
  ws = new WebSocket(protocole + location.host + "/ws?ticket=" + ticket);

  ws.onopen = function () {
    delaiReconnexion = 1000;
    definirStatut("En ligne", "ok");
    majSaisie();
    rechargerCollegues();   // remet à jour la liste et la présence après une coupure
    if (salonActuel) {
      ouvrirSalon(salonActuel.id);   // rattrape les messages manqués pendant la coupure
    }
  };

  ws.onmessage = function (e) {
    let evenement;
    try {
      evenement = JSON.parse(e.data);
    } catch (erreur) {
      return;
    }
    if (evenement.type === "message") {
      recevoirMessage(evenement.donnees);
    } else if (evenement.type === "suppression") {
      marquerSupprime(evenement.donnees.messageId, evenement.donnees.salonId);
    } else if (evenement.type === "presence") {
      majPresence(evenement.donnees.utilisateurId, evenement.donnees.enLigne);
        } else if (evenement.type === "erreur") {
          afficherErreur(evenement.donnees);
        } else if (evenement.type.startsWith("appel.") && typeof traiterEvenementAppel === "function") {
          traiterEvenementAppel(evenement);
        }
      };

    ws.onclose = function (e) {
      ws = null;
      majSaisie();
      if (typeof connexionPerdue === "function") {
        connexionPerdue();
      }
    if (deconnexionVoulue) {
      return;
    }
    if (e.code === 4401) {
      window.location.href = "/";
      return;
    }
    definirStatut("Reconnexion…", "attente");
    replanifier();
  };
}

/* ---------- Tags @ ---------- */

// Si le curseur suit un « @quelquechose », renvoie où il commence et ce qui est déjà tapé
function mentionEnCours() {
  const position = elChamp.selectionStart;
  const avant = elChamp.value.slice(0, position);
  const trouve = /(^|\s)@([^\s@]*)$/.exec(avant);
  if (!trouve) {
    return null;
  }
  return { debut: position - trouve[2].length - 1, recherche: trouve[2].toLowerCase() };
}

function fermerSuggestions() {
  suggestions = [];
  elSuggestions.hidden = true;
  elSuggestions.replaceChildren();
}

function majSuggestions() {
  const contexte = mentionEnCours();
  if (!contexte || membres.length === 0 || elChamp.disabled) {
    fermerSuggestions();
    return;
  }
  const recherche = contexte.recherche;
  suggestions = membres.filter(function (m) {
    return recherche === "" || m.nomComplet.toLowerCase().split(/\s+/).some(function (mot) {
      return mot.startsWith(recherche);
    });
  }).slice(0, 6);

  if (suggestions.length === 0) {
    fermerSuggestions();
    return;
  }
  if (indexSuggestion >= suggestions.length) {
    indexSuggestion = 0;
  }

  elSuggestions.replaceChildren();
  suggestions.forEach(function (m, i) {
    const li = document.createElement("li");
    li.className = "suggestion" + (i === indexSuggestion ? " actif" : "");
    li.setAttribute("role", "option");
    const nom = document.createElement("span");
    nom.className = "suggestion-nom";
    nom.textContent = m.nomComplet;
    const detail = document.createElement("span");
    detail.className = "suggestion-detail";
    detail.textContent = m.fonction + " · " + m.service;
    li.append(nom, detail);
    // mousedown plutôt que click : la zone de saisie ne perd ainsi pas le focus
    li.addEventListener("mousedown", function (e) {
      e.preventDefault();
      choisirSuggestion(m);
    });
    elSuggestions.append(li);
  });
  elSuggestions.hidden = false;
}

function choisirSuggestion(membre) {
  const contexte = mentionEnCours();
  if (!contexte) {
    return;
  }
  const position = elChamp.selectionStart;
  const avant = elChamp.value.slice(0, contexte.debut);
  const apres = elChamp.value.slice(position);
  const insertion = "@" + membre.nomComplet + " ";
  elChamp.value = avant + insertion + apres;
  const curseur = (avant + insertion).length;
  elChamp.setSelectionRange(curseur, curseur);
  mentionsEnCours.set(membre.id, membre.nomComplet);
  fermerSuggestions();
  ajusterHauteur();
  elChamp.focus();
}

/* ---------- Envoi d'un message ---------- */

function ajusterHauteur() {
  elChamp.style.height = "auto";
  elChamp.style.height = Math.min(elChamp.scrollHeight, 140) + "px";
}

function envoyer() {
  const contenu = elChamp.value.trim();
  if (contenu === "" || !salonActuel || !salonActuel.peutEcrire || !wsOuverte()) {
    return;
  }
  // On n'envoie que les tags dont le nom figure toujours dans le texte
  const mentions = [];
  mentionsEnCours.forEach(function (nom, id) {
    if (contenu.includes("@" + nom)) {
      mentions.push(id);
    }
  });
  ws.send(JSON.stringify({ salonId: salonActuel.id, contenu: contenu, mentions: mentions }));
  elChamp.value = "";
  mentionsEnCours.clear();
  fermerSuggestions();
  ajusterHauteur();
  afficherErreur("");
}

document.getElementById("form-message").addEventListener("submit", function (e) {
  e.preventDefault();
  envoyer();
});

elChamp.addEventListener("keydown", function (e) {
  if (suggestions.length > 0) {
    if (e.key === "ArrowDown") {
      e.preventDefault();
      indexSuggestion = (indexSuggestion + 1) % suggestions.length;
      majSuggestions();
      return;
    }
    if (e.key === "ArrowUp") {
      e.preventDefault();
      indexSuggestion = (indexSuggestion - 1 + suggestions.length) % suggestions.length;
      majSuggestions();
      return;
    }
    if (e.key === "Enter" || e.key === "Tab") {
      e.preventDefault();
      choisirSuggestion(suggestions[indexSuggestion]);
      return;
    }
    if (e.key === "Escape") {
      e.preventDefault();
      fermerSuggestions();
      return;
    }
  }
  if (e.key === "Enter" && !e.shiftKey && !e.isComposing) {
    e.preventDefault();   // Entrée envoie, Maj+Entrée va à la ligne
    envoyer();
  }
});

elChamp.addEventListener("input", function () {
  indexSuggestion = 0;
  ajusterHauteur();
  majSuggestions();
});
elChamp.addEventListener("click", majSuggestions);
elChamp.addEventListener("blur", fermerSuggestions);

/* ---------- Envoi de fichiers ---------- */

async function envoyerFichier(fichier) {
  if (!salonActuel || !salonActuel.peutEcrire || !wsOuverte()) {
    return;
  }
  if (fichier.size === 0) {
    afficherErreur("Ce fichier est vide.");
    return;
  }
  if (fichier.size > TAILLE_MAX_FICHIER) {
    afficherErreur("Fichier trop volumineux (25 Mo maximum).");
    return;
  }

  afficherErreur("");
  elJoindre.disabled = true;
  definirStatut("Envoi de « " + fichier.name + " »…", "attente");

  const donnees = new FormData();
  donnees.append("fichier", fichier);
  try {
    const reponse = await fetch("/api/salons/" + salonActuel.id + "/fichiers", {
      method: "POST",
      headers: { "X-LINA": "1" },
      body: donnees
    });
    if (reponse.status === 401) {
      window.location.href = "/";
      return;
    }
    if (!reponse.ok) {
      afficherErreur(await reponse.text());
    }
    // En cas de succès, le fichier arrive comme n'importe quel message, par le WebSocket
  } catch (erreur) {
    afficherErreur("Impossible d'envoyer le fichier.");
  } finally {
    elFichier.value = "";
    definirStatut(wsOuverte() ? "En ligne" : "Reconnexion…", wsOuverte() ? "ok" : "attente");
    majSaisie();
  }
}

elJoindre.addEventListener("click", function () {
  elFichier.click();
});

elFichier.addEventListener("change", function () {
  if (elFichier.files.length > 0) {
    envoyerFichier(elFichier.files[0]);
  }
});

// Glisser-déposer un fichier sur la conversation
const zoneConversation = document.querySelector(".conversation");
zoneConversation.addEventListener("dragover", function (e) {
  e.preventDefault();
});
zoneConversation.addEventListener("drop", function (e) {
  e.preventDefault();
  if (e.dataTransfer.files.length > 0) {
    envoyerFichier(e.dataTransfer.files[0]);
  }
});

/* ---------- Boutons ---------- */

elRecherche.addEventListener("input", function () {
  filtre = elRecherche.value.trim().toLowerCase();
  afficherCollegues();
});

document.getElementById("retour").addEventListener("click", function () {
  elAppli.classList.remove("conversation-ouverte");
});

document.getElementById("deconnexion").addEventListener("click", async function () {
  deconnexionVoulue = true;
  if (ws) {
    ws.close();
  }
  try {
    await fetch("/api/deconnexion", { method: "POST" });
  } finally {
    window.location.href = "/";
  }
});

/* ---------- Démarrage ---------- */

async function demarrer() {
  const reponse = await fetch("/api/moi");
  if (reponse.status === 401) {
    window.location.href = "/";
    return;
  }
  moi = await reponse.json();
  document.getElementById("nom").textContent = moi.nomComplet;
  document.getElementById("detail").textContent = moi.fonction + " · " + moi.service;
  document.getElementById("avatar").textContent = initiales(moi.nomComplet);
  if (moi.fonction === "Administrateur") {
    document.getElementById("lien-admin").hidden = false;
  }

  const rSalons = await fetch("/api/salons");
  salons = await rSalons.json();
  afficherListe();
  await rechargerCollegues();

  connecterWebSocket();
}

demarrer();