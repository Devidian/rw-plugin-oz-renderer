package de.omegazirkel.risingworld.maprenderer.render;

/** Schema-6 palette shared with the external renderer's map-texture-palette.ts. */
final class TerrainPalette {
    private static final int OPAQUE = 0xff000000;
    private static final int FALLBACK = 0x7a7468;
    private static final int WATER = OPAQUE | 0x496f73;

    private static final int[] NATURAL = {
        0x1b586c, 0x777b78, 0x8a867c, 0x9a9994, 0x716d64, 0x66513a, 0x4c4638, 0x705232,
        0x59462f, 0x4d4932, 0x554b34, 0x5c4e35, 0x4e5936, 0x393735, 0x25222b, 0x6a3030,
        0x8a6844, 0xd2b76f, 0xd9c58a, 0xa9a17c, 0x9b7954, 0xb48b56, 0xc4a06a, 0x9b5440,
        0x7b7266, 0xedf2f2, 0xa7d2dc, 0x446c6b, 0x8b7662, 0x4c302d, 0xa6492f, 0x77746b,
        0x555555, 0x313332, 0xb5a44d, 0x80776d, 0xa5aaa8, 0x676b70, 0xb99a45, 0x777777,
        0x777777, 0x52763b, 0x71834a, 0x8b874d, 0x77745a, 0x869c91, 0x3f6338, 0x376b36,
        0x47745d, 0x3d6654, 0x586c3f
    };

    private static final int[] PALETTE = new int[256];

    static {
        for (int i = 0; i < PALETTE.length; i++) {
            int rgb;
            if (i >= 200) {
                rgb = overlay(i - 200, 0xdbe8ea, 0.88);
            } else if (i >= 100) {
                rgb = overlay(i - 100, 0x68754a, 0.65);
            } else {
                rgb = natural(i);
            }
            PALETTE[i] = OPAQUE | rgb;
        }
        PALETTE[100] = 0xff6f7548;
        PALETTE[105] = 0xff77784b;
        PALETTE[107] = 0xff858553;
        PALETTE[110] = 0xff686d46;
        PALETTE[112] = 0xff697548;
    }

    private TerrainPalette() {
    }

    static int argb(byte texture, float height) {
        return height <= 90 ? WATER : PALETTE[Byte.toUnsignedInt(texture)];
    }

    private static int natural(int id) {
        return id < NATURAL.length ? NATURAL[id] : FALLBACK;
    }

    private static int overlay(int id, int tint, double weight) {
        int base = natural(id);
        return (blend(base >>> 16, tint >>> 16, weight) << 16)
                | (blend(base >>> 8, tint >>> 8, weight) << 8)
                | blend(base, tint, weight);
    }

    private static int blend(int base, int tint, double weight) {
        return (int) Math.round((base & 255) * (1 - weight) + (tint & 255) * weight);
    }
}
