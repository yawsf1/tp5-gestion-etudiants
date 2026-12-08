package com.universite.gestion;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.universite.gestion.repository.EtudiantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EtudiantControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EtudiantRepository repository;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void nettoyer() {
        repository.deleteAll();
    }

    @Test
    void executeLeCycleCrudComplet() throws Exception {
        mockMvc.perform(get("/api/etudiants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        String reponse = mockMvc.perform(post("/api/etudiants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nom":"Sara","email":"sara@example.com"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.nom").value("Sara"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        long id = objectMapper.readTree(reponse).get("id").asLong();

        mockMvc.perform(get("/api/etudiants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        mockMvc.perform(get("/api/etudiants/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("sara@example.com"));

        mockMvc.perform(put("/api/etudiants/{id}", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nom":"Sara Benali","email":"sara.benali@example.com"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nom").value("Sara Benali"));

        mockMvc.perform(delete("/api/etudiants/{id}", id))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/etudiants/{id}", id))
                .andExpect(status().isNotFound());
    }

    @Test
    void retourne404PourUnEtudiantInconnu() throws Exception {
        mockMvc.perform(get("/api/etudiants/{id}", 9999))
                .andExpect(status().isNotFound());

        mockMvc.perform(put("/api/etudiants/{id}", 9999)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nom":"Inconnu","email":"inconnu@example.com"}
                                """))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/etudiants/{id}", 9999))
                .andExpect(status().isNotFound());
    }
}
