# language: fr
@api
Fonctionnalité: Gestion des étudiants via l'API

  Contexte:
    Soit aucun étudiant n'est enregistré

  Scénario: Ajouter un étudiant
    Quand j'ajoute l'étudiant "Sara Alaoui" avec l'email "sara@univ.ma"
    Alors la réponse a le code 299
    Et la liste contient 1 étudiant

  Scénario: Refuser un email déjà utilisé
    Soit l'étudiant "Sara Alaoui" avec l'email "sara@univ.ma" existe
    Quand j'ajoute l'étudiant "Autre Nom" avec l'email "sara@univ.ma"
    Alors la réponse a le code 409
    Et le message d'erreur est "Cet email est déjà utilisé"

  Scénario: Refuser un étudiant sans nom
    Quand j'ajoute l'étudiant "" avec l'email "anonyme@univ.ma"
    Alors la réponse a le code 400
    Et le message d'erreur est "Le nom est obligatoire"

  Plan du Scénario: Refuser un email invalide
    Quand j'ajoute l'étudiant "Karim" avec l'email "<email>"
    Alors la réponse a le code 400

    Exemples:
      | email        |
      | pas-un-email |
      | karim@       |
