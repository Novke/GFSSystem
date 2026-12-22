package tri.novica.gfssystem.service.fajltest.docx;

import java.nio.ByteBuffer;

/** Mere slike u pikselima iz zaglavlja PNG-a ili JPEG-a; {@code null} za ostale vrste. */
record SlikaMere(int sirina, int visina) {
    static SlikaMere iz(byte[] b) {
        if (b == null) return null;
        if (b.length >= 24 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            ByteBuffer z = ByteBuffer.wrap(b);
            return od(z.getInt(16), z.getInt(20));
        }
        if (b.length < 4 || (b[0] & 0xFF) != 0xFF || (b[1] & 0xFF) != 0xD8) return null;
        for (int i = 2; i + 9 < b.length; ) {
            if ((b[i] & 0xFF) != 0xFF) return null;
            int oznaka = b[i + 1] & 0xFF;
            if (oznaka == 0xFF) { i++; continue; }
            if (oznaka == 0x01 || oznaka >= 0xD0 && oznaka <= 0xD8) { i += 2; continue; }
            // SOF0–SOF15 bez DHT (C4), JPG (C8) i DAC (CC)
            if (oznaka >= 0xC0 && oznaka <= 0xCF && oznaka != 0xC4 && oznaka != 0xC8 && oznaka != 0xCC)
                return od(dva(b, i + 7), dva(b, i + 5));
            if (oznaka == 0xDA || oznaka == 0xD9) return null;
            i += 2 + dva(b, i + 2);
        }
        return null;
    }

    private static int dva(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | b[i + 1] & 0xFF;
    }

    private static SlikaMere od(int sirina, int visina) {
        return sirina > 0 && visina > 0 ? new SlikaMere(sirina, visina) : null;
    }
}
