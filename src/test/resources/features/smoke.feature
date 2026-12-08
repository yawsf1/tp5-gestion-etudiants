# language: fr
@smoke
Fonctionnalité: Vérification rapide de l'application déployée

  Scénario: Un étudiant ajouté depuis l'interface apparaît dans la liste
    Soit je suis sur la page d'accueil
    Quand j'ajoute depuis l'interface un étudiant avec un email unique
    Alors l'étudiant ajouté apparaît dans la liste affichée
