package com.universite.gestion.cucumber;

import io.cucumber.java.After;
import io.cucumber.java.Before;
import io.cucumber.java.Scenario;
import io.cucumber.java.fr.Alors;
import io.cucumber.java.fr.Quand;
import io.cucumber.java.fr.Soit;
import java.time.Duration;
import org.openqa.selenium.By;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.springframework.beans.factory.annotation.Value;

public class UiSteps {

    @Value("${local.server.port}")
    private int port;

    private WebDriver driver;

    private String nomAjoute;

    @Before("@ui or @smoke")
    public void ouvrirLeNavigateur() {
        ChromeOptions options = new ChromeOptions();
        if (!"false".equals(System.getProperty("headless"))) {
            options.addArguments("--headless=new");
        }
        options.addArguments("--no-sandbox", "--disable-dev-shm-usage",
                "--window-size=1280,900");
        driver = new ChromeDriver(options);
    }

    @After("@ui or @smoke")
    public void fermerLeNavigateur(Scenario scenario) {
        if (driver == null) {
            return;
        }
        if (scenario.isFailed()) {
            byte[] capture = ((TakesScreenshot) driver).getScreenshotAs(OutputType.BYTES);
            scenario.attach(capture, "image/png", "capture-echec");
        }
        driver.quit();
    }

    @Soit("je suis sur la page d'accueil")
    public void jeSuisSurLaPageDAccueil() {
        driver.get(baseUrl());
    }

    @Quand("j'ajoute depuis l'interface l'étudiant {string} avec l'email {string}")
    public void jAjouteDepuisLInterface(String nom, String email) {
        saisir("nom", nom);
        saisir("email", email);
        driver.findElement(By.id("ajouter")).click();
    }

    @Alors("l'étudiant {string} apparaît dans la liste affichée")
    public void lEtudiantApparait(String nom) {
        attendre().until(d -> d.findElements(By.cssSelector("#liste .etudiant"))
                .stream().anyMatch(li -> li.getText().contains(nom)));
    }

    @Alors("le message affiché est {string}")
    public void leMessageAfficheEst(String message) {
        attendre().until(d -> message.equals(d.findElement(By.id("message")).getText()));
    }

    @Quand("j'ajoute depuis l'interface un étudiant avec un email unique")
    public void jAjouteUnEtudiantUnique() {
        String suffixe = String.valueOf(System.currentTimeMillis());
        nomAjoute = "Smoke " + suffixe;
        saisir("nom", nomAjoute);
        saisir("email", "smoke" + suffixe + "@univ.ma");
        driver.findElement(By.id("ajouter")).click();
    }

    @Alors("l'étudiant ajouté apparaît dans la liste affichée")
    public void lEtudiantAjouteApparait() {
        lEtudiantApparait(nomAjoute);
    }

    private void saisir(String identifiant, String valeur) {
        if (!valeur.isEmpty()) {
            driver.findElement(By.id(identifiant)).sendKeys(valeur);
        }
    }

    private WebDriverWait attendre() {
        return new WebDriverWait(driver, Duration.ofSeconds(5));
    }

    private String baseUrl() {
        String externe = System.getProperty("app.baseUrl");
        return externe != null ? externe : "http://localhost:" + port;
    }
}
