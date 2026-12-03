"use strict";

/* Appels audio et vidéo (WebRTC).
   Ce fichier est chargé APRÈS chat.js et utilise ses variables et fonctions :
   moi, ws, wsOuverte(), salonActuel, membres, collegues, initiales(). */

const CONFIG_RTC = { iceServers: [] };   // réseau local : ni STUN ni TURN nécessaires
const APPEL_MAX_PARTICIPANTS = 6;        // doit être identique à la valeur du serveur
const CONTRAINTES_VIDEO = { width: { ideal: 640 }, height: { ideal: 480 }, frameRate: { ideal: 24 } };

let appel = null;          // l'appel en cours (voir nouvelAppel)
let appelEntrant = null;   // l'appel qui sonne en ce moment
let sonnerie = null;
let minuteurToast = null;

function $(id) {
  return document.getElementById(id);
}

/* ---------- Interface créée par le script ---------- */

function construireInterface() {
  const racine = document.createElement("div");
  racine.innerHTML = `
    <div id="appel-toast" class="appel-toast" role="status" hidden></div>

    <div id="appel-entrant" class="appel-fond" hidden>
      <div class="appel-carte">
        <div class="appel-icone">📞</div>
        <p class="appel-titre" id="appel-entrant-titre"></p>
        <p class="appel-detail" id="appel-entrant-detail"></p>
        <div class="appel-boutons">
          <button type="button" id="appel-refuser" class="appel-bouton refuser">Refuser</button>
          <button type="button" id="appel-accepter" class="appel-bouton accepter">Accepter</button>
        </div>
      </div>
    </div>

    <div id="appel-selection" class="appel-fond" hidden>
      <div class="appel-carte large">
        <p class="appel-titre" id="appel-selection-titre"></p>
        <p class="appel-detail">Décochez les personnes à exclure de l'appel.</p>
        <ul id="appel-selection-liste" class="appel-liste"></ul>
        <p class="appel-detail" id="appel-selection-compteur"></p>
        <div class="appel-boutons">
          <button type="button" id="appel-selection-annuler" class="appel-bouton">Annuler</button>
          <button type="button" id="appel-selection-lancer" class="appel-bouton accepter">Appeler</button>
        </div>
      </div>
    </div>

    <div id="appel-ecran" class="appel-ecran" hidden>
      <p id="appel-etat" class="appel-etat"></p>
      <div id="appel-grille" class="appel-grille"></div>
      <div class="appel-barre">
        <button type="button" id="appel-micro" class="appel-rond" title="Couper le micro">🎤</button>
        <button type="button" id="appel-camera" class="appel-rond" title="Couper la caméra">📷</button>
        <button type="button" id="appel-raccrocher" class="appel-rond raccrocher" title="Raccrocher">📵</button>
      </div>
    </div>`;
  document.body.append(...racine.children);
}

function afficherToast(texte) {
  const el = $("appel-toast");
  el.textContent = texte;
  el.hidden = false;
  clearTimeout(minuteurToast);
  minuteurToast = setTimeout(function () { el.hidden = true; }, 5000);
}

function envoyerWs(objet) {
  if (wsOuverte()) {
    ws.send(JSON.stringify(objet));
  }
}

function appelsPossibles() {
  return window.isSecureContext
    && Boolean(navigator.mediaDevices && navigator.mediaDevices.getUserMedia)
    && typeof RTCPeerConnection === "function";
}

function presenceDe(id) {
  const c = collegues.find(function (x) { return x.id === id; });
  return Boolean(c && c.enLigne);
}

/* ---------- Micro et caméra ---------- */

function messageErreurMedia(e) {
  if (e && e.name === "NotAllowedError") {
    return "autorisation refusée.";
  }
  if (e && e.name === "NotFoundError") {
    return "aucun périphérique trouvé.";
  }
  if (e && e.name === "NotReadableError") {
    return "le périphérique est déjà utilisé par un autre programme.";
  }
  return (e && e.name) ? e.name : "erreur inconnue.";
}

async function obtenirFlux(video) {
  try {
    return await navigator.mediaDevices.getUserMedia({
      audio: true,
      video: video ? CONTRAINTES_VIDEO : false
    });
  } catch (erreur) {
    if (video) {
      try {
        const audioSeul = await navigator.mediaDevices.getUserMedia({ audio: true });
        afficherToast("Caméra indisponible (" + messageErreurMedia(erreur) + ") : appel en audio seulement.");
        return audioSeul;
      } catch (erreur2) {
        // on retombe sur le message d'erreur ci-dessous
      }
    }
    afficherToast("Impossible d'utiliser le micro : " + messageErreurMedia(erreur));
    return null;
  }
}

/* ---------- Sonnerie ---------- */

function demarrerSonnerie() {
  try {
    const Contexte = window.AudioContext || window.webkitAudioContext;
    const contexte = new Contexte();
    const bip = function () {
      const oscillateur = contexte.createOscillator();
      const gain = contexte.createGain();
      oscillateur.frequency.value = 440;
      gain.gain.value = 0.05;
      oscillateur.connect(gain);
      gain.connect(contexte.destination);
      oscillateur.start();
      oscillateur.stop(contexte.currentTime + 0.4);
    };
    bip();
    sonnerie = { contexte: contexte, minuteur: setInterval(bip, 1500) };
  } catch (erreur) {
    sonnerie = null;
  }
  if (navigator.vibrate) {
    navigator.vibrate([400, 200, 400]);
  }
}

function arreterSonnerie() {
  if (sonnerie) {
    clearInterval(sonnerie.minuteur);
    sonnerie.contexte.close();
    sonnerie = null;
  }
  if (navigator.vibrate) {
    navigator.vibrate(0);
  }
}

/* ---------- Tuiles et état de l'appel ---------- */

function creerTuile(nom, locale) {
  const element = document.createElement("div");
  element.className = "tuile sans-video" + (locale ? " locale" : "");

  const video = document.createElement("video");
  video.autoplay = true;
  video.playsInline = true;
  video.muted = locale;   // jamais le son de sa propre voix

  const avatar = document.createElement("div");
  avatar.className = "avatar-tuile";
  avatar.textContent = initiales(nom);

  const etiquette = document.createElement("span");
  etiquette.className = "nom-tuile";
  etiquette.textContent = nom + (locale ? " (vous)" : "");

  const etat = document.createElement("span");
  etat.className = "etat-tuile";

  element.append(video, avatar, etiquette, etat);
  $("appel-grille").append(element);
  return { element: element, video: video, etat: etat };
}

function nouvelAppel(salonId, flux, appelant) {
  return {
    id: null,
    salonId: salonId,
    appelant: appelant,
    video: flux.getVideoTracks().length > 0,
    fluxLocal: flux,
    liens: new Map(),   // numéro de la personne -> { id, nom, pc, tuile, candidatsEnAttente, distanteFixee }
    noms: new Map(),
    micro: true,
    camera: true,
    tuileLocale: null,
    invitesTexte: ""
  };
}

function nomDe(id) {
  const connu = appel.noms.get(id);
  if (connu) {
    return connu;
  }
  const c = collegues.find(function (x) { return x.id === id; });
  return c ? c.nomComplet : "Participant";
}

function majEtatAppel() {
  if (!appel) {
    return;
  }
  const autres = appel.liens.size;
  let texte;
  if (autres === 0) {
    texte = appel.appelant ? "Sonnerie…" + appel.invitesTexte : "Connexion…";
  } else {
    texte = (autres + 1) + " participants";
  }
  $("appel-etat").textContent = texte;
}

function afficherEcran() {
  $("appel-grille").replaceChildren();
  appel.tuileLocale = creerTuile(moi.nomComplet, true);
  appel.tuileLocale.video.srcObject = appel.fluxLocal;
  if (appel.video) {
    appel.tuileLocale.element.classList.remove("sans-video");
  }
  $("appel-micro").textContent = "🎤";
  $("appel-micro").classList.remove("coupe");
  $("appel-camera").textContent = "📷";
  $("appel-camera").classList.remove("coupe");
  $("appel-camera").hidden = !appel.video;
  $("appel-ecran").hidden = false;
  majEtatAppel();
  majBoutonsAppel();
}

function nettoyerAppel() {
  if (!appel) {
    return;
  }
  appel.liens.forEach(function (lien) {
    if (lien.pc) {
      lien.pc.close();
    }
  });
  appel.fluxLocal.getTracks().forEach(function (piste) { piste.stop(); });
  $("appel-grille").replaceChildren();
  $("appel-ecran").hidden = true;
  appel = null;
  majBoutonsAppel();
}

function raccrocher() {
  if (!appel) {
    return;
  }
  if (appel.id) {
    envoyerWs({ type: "appel.quitter", appelId: appel.id });
  }
  nettoyerAppel();
}

function basculerMicro() {
  appel.micro = !appel.micro;
  appel.fluxLocal.getAudioTracks().forEach(function (piste) { piste.enabled = appel.micro; });
  $("appel-micro").textContent = appel.micro ? "🎤" : "🔇";
  $("appel-micro").title = appel.micro ? "Couper le micro" : "Réactiver le micro";
  $("appel-micro").classList.toggle("coupe", !appel.micro);
}

function basculerCamera() {
  appel.camera = !appel.camera;
  appel.fluxLocal.getVideoTracks().forEach(function (piste) { piste.enabled = appel.camera; });
  $("appel-camera").textContent = appel.camera ? "📷" : "🚫";
  $("appel-camera").title = appel.camera ? "Couper la caméra" : "Réactiver la caméra";
  $("appel-camera").classList.toggle("coupe", !appel.camera);
}

/* ---------- Connexions WebRTC avec chaque participant ---------- */

function creerLien(id, nom) {
  const existant = appel.liens.get(id);
  if (existant) {
    return existant;
  }
  appel.noms.set(id, nom);
  const lien = {
    id: id,
    nom: nom,
    pc: null,
    tuile: creerTuile(nom, false),
    candidatsEnAttente: [],
    distanteFixee: false
  };
  appel.liens.set(id, lien);
  majEtatAppel();
  return lien;
}

function retirerLien(id) {
  const lien = appel.liens.get(id);
  if (!lien) {
    return;
  }
  if (lien.pc) {
    lien.pc.close();
  }
  lien.tuile.element.remove();
  appel.liens.delete(id);
  majEtatAppel();
}

function envoyerSignal(vers, signal) {
  envoyerWs({ type: "appel.signal", appelId: appel.id, vers: vers, signal: signal });
}

function creerConnexion(lien) {
  const pc = new RTCPeerConnection(CONFIG_RTC);
  lien.pc = pc;

  appel.fluxLocal.getTracks().forEach(function (piste) {
    pc.addTrack(piste, appel.fluxLocal);
  });

  pc.onicecandidate = function (e) {
    if (e.candidate) {
      envoyerSignal(lien.id, { candidat: e.candidate.toJSON() });
    }
  };

  pc.ontrack = function (e) {
    const flux = e.streams[0];
    if (!flux) {
      return;
    }
    lien.tuile.video.srcObject = flux;
    lien.tuile.element.classList.toggle("sans-video", flux.getVideoTracks().length === 0);
    lien.tuile.video.play().catch(function () { /* la lecture démarrera au prochain geste */ });
  };

  pc.onconnectionstatechange = function () {
    const etat = pc.connectionState;
    if (etat === "connected") {
      lien.tuile.etat.textContent = "";
    } else if (etat === "connecting" || etat === "new") {
      lien.tuile.etat.textContent = "Connexion…";
    } else if (etat === "disconnected") {
      lien.tuile.etat.textContent = "Connexion instable…";
    } else if (etat === "failed") {
      lien.tuile.etat.textContent = "Échec de la connexion";
      afficherToast("Connexion impossible avec " + lien.nom + " : vérifiez le pare-feu (UDP) et le réseau.");
    }
  };
  return pc;
}

// Celui qui rejoint l'appel envoie une offre à chaque personne déjà présente
async function appelerLien(lien) {
  const pc = creerConnexion(lien);
  const offre = await pc.createOffer();
  await pc.setLocalDescription(offre);
  envoyerSignal(lien.id, { description: pc.localDescription.toJSON() });
}

async function recevoirSignal(d) {
  if (!appel || d.appelId !== appel.id) {
    return;
  }
  const lien = creerLien(d.de, nomDe(d.de));
  const signal = d.signal;
  try {
    if (signal.description) {
      if (!lien.pc) {
        creerConnexion(lien);
      }
      await lien.pc.setRemoteDescription(signal.description);
      lien.distanteFixee = true;
      for (const candidat of lien.candidatsEnAttente) {
        await lien.pc.addIceCandidate(candidat);
      }
      lien.candidatsEnAttente = [];
      if (signal.description.type === "offer") {
        const reponse = await lien.pc.createAnswer();
        await lien.pc.setLocalDescription(reponse);
        envoyerSignal(lien.id, { description: lien.pc.localDescription.toJSON() });
      }
    } else if (signal.candidat) {
      if (lien.pc && lien.distanteFixee) {
        await lien.pc.addIceCandidate(signal.candidat);
      } else {
        lien.candidatsEnAttente.push(signal.candidat);   // l'offre n'est pas encore traitée
      }
    }
  } catch (erreur) {
    console.error("Signal d'appel refusé :", erreur);
  }
}

/* ---------- Lancer un appel ---------- */

async function demarrerAppel(salonId, invites, video) {
  const flux = await obtenirFlux(video);
  if (!flux) {
    return;
  }
  appel = nouvelAppel(salonId, flux, true);
  afficherEcran();
  envoyerWs({ type: "appel.demarrer", salonId: salonId, invites: invites, video: appel.video });
}

function lancerAppel(video) {
  if (!salonActuel || appel !== null) {
    return;
  }
  if (!appelsPossibles()) {
    afficherToast("Les appels demandent une connexion sécurisée (https://…:9443) et un navigateur récent.");
    return;
  }
  if (salonActuel.prive) {
    demarrerAppel(salonActuel.id, [], video);   // le serveur sait qui est l'autre personne
  } else {
    ouvrirSelection(video);
  }
}

/* Appel de groupe : on choisit les personnes, on peut en exclure */

function fermerSelection() {
  $("appel-selection").hidden = true;
}

function ouvrirSelection(video) {
  const max = APPEL_MAX_PARTICIPANTS - 1;
  const candidats = membres.map(function (m) {
    return { id: m.id, nom: m.nomComplet, detail: m.fonction + " · " + m.service, enLigne: presenceDe(m.id) };
  });
  if (candidats.length === 0) {
    afficherToast("Personne d'autre à appeler dans ce salon.");
    return;
  }

  $("appel-selection-titre").textContent =
    (video ? "Appel vidéo" : "Appel audio") + " dans « " + salonActuel.nom + " »";
  const liste = $("appel-selection-liste");
  liste.replaceChildren();

  const compteur = $("appel-selection-compteur");
  const lancer = $("appel-selection-lancer");
  const coches = [];

  function majCompteur() {
    const n = coches.filter(function (c) { return c.checked; }).length;
    compteur.textContent = n + " personne(s) sélectionnée(s) · maximum " + max;
    lancer.disabled = n === 0;
  }

  let preCochees = 0;
  candidats.forEach(function (c) {
    const li = document.createElement("li");
    li.className = "appel-ligne" + (c.enLigne ? "" : " hors-ligne");
    const label = document.createElement("label");

    const coche = document.createElement("input");
    coche.type = "checkbox";
    coche.value = String(c.id);
    coche.disabled = !c.enLigne;
    if (c.enLigne && preCochees < max) {
      coche.checked = true;   // tout le monde est coché par défaut : on décoche ceux qu'on exclut
      preCochees++;
    }
    coche.addEventListener("change", function () {
      const n = coches.filter(function (x) { return x.checked; }).length;
      if (n > max) {
        coche.checked = false;
        afficherToast("Maximum " + max + " personnes appelées.");
      }
      majCompteur();
    });
    coches.push(coche);

    const texte = document.createElement("span");
    texte.className = "appel-ligne-texte";
    const nom = document.createElement("span");
    nom.className = "appel-ligne-nom";
    nom.textContent = c.nom;
    const detail = document.createElement("span");
    detail.className = "appel-ligne-detail";
    detail.textContent = c.detail + (c.enLigne ? "" : " · hors ligne");
    texte.append(nom, detail);

    label.append(coche, texte);
    li.append(label);
    liste.append(li);
  });

  $("appel-selection-annuler").onclick = fermerSelection;
  lancer.onclick = function () {
    const ids = coches.filter(function (c) { return c.checked; })
      .map(function (c) { return Number(c.value); });
    fermerSelection();
    demarrerAppel(salonActuel.id, ids, video);
  };
  majCompteur();
  $("appel-selection").hidden = false;
}

/* ---------- Appel entrant ---------- */

function masquerEntrant() {
  arreterSonnerie();
  $("appel-entrant").hidden = true;
  appelEntrant = null;
}

function recevoirAppelEntrant(d) {
  if (appel !== null || appelEntrant !== null) {
    // déjà occupé : on décline sans bruit
    envoyerWs({ type: "appel.repondre", appelId: d.appelId, accepte: false });
    return;
  }
  appelEntrant = d;
  $("appel-entrant-titre").textContent =
    (d.video ? "Appel vidéo" : "Appel audio") + " de " + d.de.nom;
  const autres = d.invites.filter(function (p) { return p.id !== moi.id; })
    .map(function (p) { return p.nom; });
  let detail = d.salonPrive ? "" : "Dans « " + d.salonNom + " »";
  if (autres.length > 0) {
    detail += (detail ? " · " : "") + "Avec " + autres.join(", ");
  }
  $("appel-entrant-detail").textContent = detail;
  $("appel-entrant").hidden = false;
  demarrerSonnerie();
}

async function accepterEntrant() {
  const d = appelEntrant;
  if (!d) {
    return;
  }
  masquerEntrant();
  if (!appelsPossibles()) {
    afficherToast("Pour décrocher, ouvrez la page en https://…:9443 avec un navigateur récent.");
    envoyerWs({ type: "appel.repondre", appelId: d.appelId, accepte: false });
    return;
  }
  const flux = await obtenirFlux(d.video);
  if (!flux) {
    envoyerWs({ type: "appel.repondre", appelId: d.appelId, accepte: false });
    return;
  }
  appel = nouvelAppel(d.salonId, flux, false);
  appel.id = d.appelId;
  d.invites.forEach(function (p) { appel.noms.set(p.id, p.nom); });
  appel.noms.set(d.de.id, d.de.nom);
  afficherEcran();
  envoyerWs({ type: "appel.repondre", appelId: d.appelId, accepte: true });
}

function refuserEntrant() {
  const d = appelEntrant;
  if (!d) {
    return;
  }
  masquerEntrant();
  envoyerWs({ type: "appel.repondre", appelId: d.appelId, accepte: false });
}

/* ---------- Événements envoyés par le serveur ---------- */

function traiterEvenementAppel(evenement) {
  const d = evenement.donnees;
  switch (evenement.type) {
    case "appel.cree":
      if (!appel) {
        // l'appel a été abandonné entre-temps : on le quitte aussitôt
        envoyerWs({ type: "appel.quitter", appelId: d.appelId });
        break;
      }
      appel.id = d.appelId;
      d.invites.forEach(function (p) { appel.noms.set(p.id, p.nom); });
      appel.invitesTexte = " (" + d.invites.map(function (p) { return p.nom; }).join(", ") + ")";
      majEtatAppel();
      break;

    case "appel.entrant":
      recevoirAppelEntrant(d);
      break;

    case "appel.annule":
      if (appelEntrant && appelEntrant.appelId === d.appelId) {
        masquerEntrant();
      }
      break;

    case "appel.participants":
      // Je viens de décrocher : j'appelle chaque personne déjà présente
      if (appel && appel.id === d.appelId) {
        d.participants.forEach(function (p) {
          appelerLien(creerLien(p.id, p.nom)).catch(function (erreur) {
            console.error("Offre impossible :", erreur);
          });
        });
      }
      break;

    case "appel.arrivee":
      // Quelqu'un décroche : il va m'envoyer une offre, je prépare sa tuile
      if (appel && appel.id === d.appelId) {
        creerLien(d.utilisateur.id, d.utilisateur.nom);
      }
      break;

    case "appel.signal":
      recevoirSignal(d);
      break;

    case "appel.depart":
      if (appel && appel.id === d.appelId) {
        afficherToast(nomDe(d.utilisateurId) + " a quitté l'appel.");
        retirerLien(d.utilisateurId);
      }
      break;

    case "appel.refus":
      if (appel && appel.id === d.appelId) {
        afficherToast(d.nom + " a refusé l'appel.");
      }
      break;

    case "appel.termine":
      if (appel && appel.id === d.appelId) {
        afficherToast(d.raison);
        nettoyerAppel();
      }
      break;

    case "appel.erreur":
      afficherToast(d.message);
      if (appel && appel.liens.size === 0) {
        nettoyerAppel();   // l'appel n'a pas pu démarrer ou être rejoint
      }
      break;

    default:
      break;
  }
}

/* ---------- Boutons et liaison avec chat.js ---------- */

function majBoutonsAppel() {
  const audio = $("appel-audio");
  const video = $("appel-video");
  if (!audio || !video) {
    return;
  }
  const visible = salonActuel !== null && wsOuverte() && appel === null;
  audio.hidden = !visible;
  video.hidden = !visible;
}

// Appelé par chat.js quand la connexion au serveur est perdue
function connexionPerdue() {
  if (appelEntrant) {
    masquerEntrant();
  }
  if (appel) {
    afficherToast("Connexion au serveur perdue : appel terminé.");
    nettoyerAppel();
  }
}

construireInterface();
$("appel-audio").addEventListener("click", function () { lancerAppel(false); });
$("appel-video").addEventListener("click", function () { lancerAppel(true); });
$("appel-accepter").addEventListener("click", accepterEntrant);
$("appel-refuser").addEventListener("click", refuserEntrant);
$("appel-micro").addEventListener("click", basculerMicro);
$("appel-camera").addEventListener("click", basculerCamera);
$("appel-raccrocher").addEventListener("click", raccrocher);
majBoutonsAppel();