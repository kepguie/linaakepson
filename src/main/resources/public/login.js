const ongletConnexion = document.getElementById("onglet-connexion");
const ongletInscription = document.getElementById("onglet-inscription");
const panneauConnexion = document.getElementById("panneau-connexion");
const panneauInscription = document.getElementById("panneau-inscription");

const formConnexion = document.getElementById("form-connexion");
const formInscription = document.getElementById("form-inscription");
const messageConnexion = document.getElementById("message-connexion");
const messageInscription = document.getElementById("message-inscription");

function afficherMessage(element, texte, type) {
  element.textContent = texte;   // textContent : le texte reçu n'est jamais interprété comme du HTML
  element.className = "message " + type;
}

function afficherOnglet(nom) {
  const connexion = nom === "connexion";
  panneauConnexion.hidden = !connexion;
  panneauInscription.hidden = connexion;
  ongletConnexion.classList.toggle("actif", connexion);
  ongletInscription.classList.toggle("actif", !connexion);
  ongletConnexion.setAttribute("aria-selected", String(connexion));
  ongletInscription.setAttribute("aria-selected", String(!connexion));
  afficherMessage(messageConnexion, "", "");
  afficherMessage(messageInscription, "", "");
}

ongletConnexion.addEventListener("click", function () { afficherOnglet("connexion"); });
ongletInscription.addEventListener("click", function () { afficherOnglet("inscription"); });

// Les petits yeux : afficher ou masquer un mot de passe
document.querySelectorAll(".oeil").forEach(function (bouton) {
  bouton.addEventListener("click", function () {
    const champ = document.getElementById(bouton.dataset.cible);
    const estCache = champ.type === "password";
    champ.type = estCache ? "text" : "password";
    bouton.setAttribute("aria-label",
      estCache ? "Masquer le mot de passe" : "Afficher le mot de passe");
  });
});

// Connexion : envoyée au serveur
formConnexion.addEventListener("submit", async function (evenement) {
  evenement.preventDefault();
  const identifiant = document.getElementById("identifiant").value.trim();
  const motDePasse = document.getElementById("mot-de-passe").value;

  if (identifiant === "" || motDePasse === "") {
    afficherMessage(messageConnexion, "Veuillez remplir les deux champs.", "erreur");
    return;
  }

  afficherMessage(messageConnexion, "Connexion…", "");
  try {
    const reponse = await fetch("/api/connexion", {
      method: "POST",
      body: new URLSearchParams({ identifiant: identifiant, mot_de_passe: motDePasse })
    });
    if (reponse.ok) {
      window.location.href = "/chat";
    } else {
      afficherMessage(messageConnexion, await reponse.text(), "erreur");
    }
  } catch (erreur) {
    afficherMessage(messageConnexion, "Impossible de joindre le serveur.", "erreur");
  }
});
// Inscription : envoyée au serveur
formInscription.addEventListener("submit", async function (evenement) {
  evenement.preventDefault();

  const code = document.getElementById("code").value.trim();
  const nomComplet = document.getElementById("nom-complet").value.trim();
  const identifiant = document.getElementById("nouvel-identifiant").value.trim();
  const motDePasse = document.getElementById("nouveau-mot-de-passe").value;
  const confirmation = document.getElementById("confirmation").value;
  const bouton = document.getElementById("bouton-inscription");

  if (code === "" || nomComplet === "" || identifiant === "" || motDePasse === "") {
    afficherMessage(messageInscription, "Tous les champs sont obligatoires.", "erreur");
    return;
  }
  if (motDePasse !== confirmation) {
    afficherMessage(messageInscription, "Les deux mots de passe ne sont pas identiques.", "erreur");
    return;
  }

  bouton.disabled = true;
  afficherMessage(messageInscription, "Création du compte…", "");

  try {
    const reponse = await fetch("/api/inscription", {
      method: "POST",
      body: new URLSearchParams({
        code: code,
        nom_complet: nomComplet,
        identifiant: identifiant,
        mot_de_passe: motDePasse
      })
    });
    const texte = await reponse.text();

    if (reponse.status === 201) {
      formInscription.reset();
      afficherOnglet("connexion");
      document.getElementById("identifiant").value = identifiant.toLowerCase();
      afficherMessage(messageConnexion,
        "Compte créé. Vous pouvez maintenant vous identifier.", "succes");
    } else {
      afficherMessage(messageInscription, texte, "erreur");
    }
  } catch (erreur) {
    afficherMessage(messageInscription, "Impossible de joindre le serveur.", "erreur");
  } finally {
    bouton.disabled = false;
  }
});