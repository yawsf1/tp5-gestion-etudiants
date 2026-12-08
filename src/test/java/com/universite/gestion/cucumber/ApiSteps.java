package com.universite.gestion.cucumber;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.universite.gestion.model.Etudiant;
import com.universite.gestion.repository.EtudiantRepository;
import io.cucumber.java.fr.Alors;
import io.cucumber.java.fr.Quand;
import io.cucumber.java.fr.Soit;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

public class ApiSteps {

    @Autowired
    private EtudiantRepository repository;

    @Value("${local.server.port}")
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();

    private HttpResponse<String> reponse;

    @Soit("aucun étudiant n'est enregistré")
    public void aucunEtudiantNEstEnregistre() {
        repository.deleteAll();
    }

    @Soit("l'étudiant {string} avec l'email {string} existe")
    public void lEtudiantExiste(String nom, String email) {
        repository.save(new Etudiant(nom, email));
    }

    @Quand("j'ajoute l'étudiant {string} avec l'email {string}")
    public void jAjouteLEtudiant(String nom, String email) throws Exception {
        String json = "{\"nom\":\"" + nom + "\",\"email\":\"" + email + "\"}";
        HttpRequest requete = HttpRequest
                .newBuilder(URI.create("http://localhost:" + port + "/api/etudiants"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        reponse = client.send(requete, HttpResponse.BodyHandlers.ofString());
    }

    @Alors("la réponse a le code {int}")
    public void laReponseALeCode(int code) {
        assertEquals(code, reponse.statusCode());
    }

    @Alors("le message d'erreur est {string}")
    public void leMessageDErreurEst(String message) {
        assertTrue(reponse.body().contains(message), "Réponse reçue : " + reponse.body());
    }

    @Alors("la liste contient {int} étudiant(s)")
    public void laListeContient(int attendu) {
        assertEquals(attendu, repository.count());
    }
}
