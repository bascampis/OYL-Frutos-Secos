
package cl.oyl.catalog;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;

import javax.imageio.ImageIO;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/products")
public class ProductPhotoController {

    private final ProductService productService;

    // Carpeta donde se guardan las fotos en Spring Boot
    private final Path photoDirectory = Path.of("data", "photos");

    public ProductPhotoController(ProductService productService) {
        this.productService = productService;
    }

    private Path photoPath(String id) {
        // Nombre seguro: evita utilizar directamente el ID como ruta
        String name = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(id.getBytes(StandardCharsets.UTF_8));

        return photoDirectory.resolve(name + ".png");
    }

    // Subir o reemplazar foto de producto
    @PostMapping(
            value = "/{id}/photo",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public Map<String, String> uploadPhoto(
            @PathVariable String id,
            @RequestParam("file") MultipartFile file
    ) throws IOException {

        // Verificar que el producto existe
        productService.get(id);

        if (file.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Selecciona una imagen"
            );
        }

        if (file.getSize() > 5 * 1024 * 1024) {
            throw new ResponseStatusException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "La imagen supera los 5 MB"
            );
        }

        String type = file.getContentType();

        if (!"image/jpeg".equals(type) &&
                !"image/png".equals(type)) {
            throw new ResponseStatusException(
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Solo se permiten JPG y PNG"
            );
        }

        BufferedImage image;

        try (InputStream input = file.getInputStream()) {
            image = ImageIO.read(input);
        }

        if (image == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "El archivo no es una imagen valida"
            );
        }

        Files.createDirectories(photoDirectory);

        // Guardar todas las fotos en formato PNG
        boolean saved = ImageIO.write(
                image,
                "png",
                photoPath(id).toFile()
        );

        if (!saved) {
            throw new IOException("No se pudo guardar la imagen");
        }

        return Map.of(
                "message", "Foto de producto guardada",
                "url", "/api/products/" + id + "/photo"
        );
    }

    // Consultar la foto de un producto
    @GetMapping("/{id}/photo")
    public ResponseEntity<byte[]> getPhoto(
            @PathVariable String id
    ) throws IOException {

        productService.get(id);

        Path path = photoPath(id);

        if (!Files.exists(path)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "El producto no tiene foto"
            );
        }

        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noStore())
                .body(Files.readAllBytes(path));
    }
}
