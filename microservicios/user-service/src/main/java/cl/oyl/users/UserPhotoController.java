
package cl.oyl.users;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
@RequestMapping("/api/users")
public class UserPhotoController {

    private final UserService userService;

    // Las fotos se guardan en el backend, no en H2.
    private final Path photoDirectory = Path.of("data", "photos");

    public UserPhotoController(UserService userService) {
        this.userService = userService;
    }

    // Subir o reemplazar foto de perfil
    @PostMapping(
            value = "/{id}/photo",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public Map<String, String> uploadPhoto(
            @PathVariable Long id,
            @RequestParam("file") MultipartFile file
    ) throws IOException {

        // Comprobar que el usuario existe
        userService.get(id);

        if (file.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Selecciona una foto"
            );
        }

        if (file.getSize() > 5 * 1024 * 1024) {
            throw new ResponseStatusException(
                    HttpStatus.PAYLOAD_TOO_LARGE,
                    "La foto supera los 5 MB"
            );
        }

        String type = file.getContentType();

        if (!"image/jpeg".equals(type) && !"image/png".equals(type)) {
            throw new ResponseStatusException(
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Solo se permiten fotos JPG o PNG"
            );
        }

        BufferedImage image = ImageIO.read(file.getInputStream());

        if (image == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "El archivo no es una imagen válida"
            );
        }

        Files.createDirectories(photoDirectory);

        String extension = "image/png".equals(type) ? ".png" : ".jpg";

        Path destination = photoDirectory.resolve("user-" + id + extension);

        Files.copy(
                file.getInputStream(),
                destination,
                StandardCopyOption.REPLACE_EXISTING
        );

        // Evitar conservar la versión anterior con otra extensión
        String otherExtension = ".png".equals(extension) ? ".jpg" : ".png";
        Files.deleteIfExists(
                photoDirectory.resolve("user-" + id + otherExtension)
        );

        return Map.of(
                "message", "Foto guardada correctamente",
                "url", "/api/users/" + id + "/photo"
        );
    }

    // Descargar foto de perfil
    @GetMapping("/{id}/photo")
    public ResponseEntity<byte[]> getPhoto(
            @PathVariable Long id
    ) throws IOException {

        userService.get(id);

        Path jpg = photoDirectory.resolve("user-" + id + ".jpg");
        Path png = photoDirectory.resolve("user-" + id + ".png");

        Path photo;
        MediaType mediaType;

        if (Files.exists(jpg)) {
            photo = jpg;
            mediaType = MediaType.IMAGE_JPEG;
        } else if (Files.exists(png)) {
            photo = png;
            mediaType = MediaType.IMAGE_PNG;
        } else {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "El usuario no tiene foto"
            );
        }

        return ResponseEntity.ok()
                .contentType(mediaType)
                .cacheControl(CacheControl.noStore())
                .body(Files.readAllBytes(photo));
    }
}
