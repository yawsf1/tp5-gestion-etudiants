package com.universite.gestion.controller;

import com.universite.gestion.model.Etudiant;
import com.universite.gestion.repository.EtudiantRepository;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/etudiants")
public class EtudiantController {

    private final EtudiantRepository repository;

    public EtudiantController(EtudiantRepository repository) {
        this.repository = repository;
    }

    // READ : afficher tous les étudiants
    @GetMapping
    public List<Etudiant> lister() {
        return repository.findAll();
    }

    // READ : afficher un étudiant par son identifiant
    @GetMapping("/{id}")
    public ResponseEntity<Etudiant> chercher(@PathVariable Long id) {
        return repository.findById(id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    // CREATE : ajouter un étudiant
    @PostMapping
    public ResponseEntity<Etudiant> creer(@Valid @RequestBody Etudiant etudiant) {
        Etudiant enregistre = repository.save(etudiant);
        return ResponseEntity.created(URI.create("/api/etudiants/" + enregistre.getId()))
                .body(enregistre);
    }

    // UPDATE : modifier un étudiant
    @PutMapping("/{id}")
    public ResponseEntity<Etudiant> modifier(@PathVariable Long id,
                                             @Valid @RequestBody Etudiant modification) {
        return repository.findById(id)
                .map(etudiant -> {
                    etudiant.setNom(modification.getNom());
                    etudiant.setEmail(modification.getEmail());
                    return ResponseEntity.ok(repository.save(etudiant));
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    // DELETE : supprimer un étudiant
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id) {
        if (!repository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        repository.deleteById(id);
        return ResponseEntity.noContent().build();
    }
}
