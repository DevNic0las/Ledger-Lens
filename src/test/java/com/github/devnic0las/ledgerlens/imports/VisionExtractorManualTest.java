package com.github.devnic0las.ledgerlens.imports;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Teste manual: lê uma imagem real do disco e exercita o provedor de visão.
 * Desabilitado para não fazer rede no build normal.
 */
@Disabled("Manual: remova @Disabled e defina VISION_IMAGE_PATH")
class VisionExtractorManualTest {

    @Test
    void extraiImagemDoDisco() throws Exception {
        String imagePath = System.getenv("VISION_IMAGE_PATH");
        if (imagePath == null || imagePath.isBlank()) {
            throw new IllegalStateException("Defina VISION_IMAGE_PATH com o caminho de uma imagem");
        }

        Path image = Path.of(imagePath);
        String contentType = URLConnection.guessContentTypeFromName(image.getFileName().toString());
        if (contentType == null) {
            throw new IllegalStateException("Não foi possível inferir o content-type de " + image);
        }

        VisionProperties props = new VisionProperties(
                System.getenv("LEDGERLENS_SUGGESTER_BASE_URL"),
                System.getenv("LEDGERLENS_SUGGESTER_API_KEY"),
                System.getenv("LEDGERLENS_SUGGESTER_MODEL"),
                System.getenv("LEDGERLENS_SUGGESTER_PATH"));
        VisionExtractor extractor = new VisionExtractor(RestClient.builder(), props);

        extractor.extract(Files.readAllBytes(image), contentType);
    }
}
