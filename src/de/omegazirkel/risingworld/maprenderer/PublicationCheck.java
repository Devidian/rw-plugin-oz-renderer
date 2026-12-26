package de.omegazirkel.risingworld.maprenderer;

import com.google.gson.JsonParser;
import de.omegazirkel.risingworld.maprenderer.http.Publication;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Runs on the existing worker. Never schedules tile generation or acknowledges raw data. */
final class PublicationCheck {
    private PublicationCheck() {}

    static Map<String,String> run(Connection db, Publication publication) {
        boolean valid;
        try {
            var json = JsonParser.parseString(new String(publication.read("metadata.json"),
                    StandardCharsets.UTF_8)).getAsJsonObject();
            valid = json.get("schemaVersion").getAsInt() == 6 && json.get("tileSize").getAsInt() == 256
                    && json.get("nativeZoom").getAsInt() == 8
                    && (Publication.ROOT + "tile?path={z}/{x}/{y}.png").equals(json.get("tileUrl").getAsString());
        } catch (Exception missing) { valid = false; }
        String terrain = sample(db, publication, "8/");
        String satellite = sample(db, publication, "satellite/8/");
        return Map.of("test", "done", "metadata", Boolean.toString(valid),
                "terrain", terrain.endsWith(".png") ? "ok" : terrain,
                "sample", valid && terrain.endsWith(".png") ? terrain : "",
                "photo", satellite.endsWith(".png") ? "ok" : satellite);
    }

    private static String sample(Connection db, Publication publication, String prefix) {
        // The sizes index stores native path separators, including on Windows.
        String nativePrefix = prefix.replace('/', java.io.File.separatorChar);
        try (var statement = db.prepareStatement("SELECT path FROM sizes WHERE path >= ? AND path < ? LIMIT 1")) {
            statement.setString(1, nativePrefix);
            statement.setString(2, nativePrefix.substring(0, nativePrefix.length() - 1)
                    + (char) (java.io.File.separatorChar + 1));
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) return "empty";
                String path = rows.getString(1).replace(java.io.File.separatorChar, '/');
                byte[] bytes = publication.read(path);
                var reader = ImageIO.getImageReadersByFormatName("png").next();
                try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                    reader.setInput(input);
                    return reader.getWidth(0) == 256 && reader.getHeight(0) == 256 && reader.read(0) != null
                            ? path : "invalid";
                } finally { reader.dispose(); }
            }
        } catch (Exception unreadable) { return "invalid"; }
    }
}
