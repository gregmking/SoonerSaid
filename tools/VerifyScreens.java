import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Compare stable, deterministic renders. Ignore small differences in edge rasterization. */
class VerifyScreens {
    public static void main(String[] args) throws Exception {
        compare("bar", "tools/screens/bar.png");
        compare("pill", "tools/screens/pill.png");
        compare("setup3", ".github/readme/button.png");
        compare("style", "tools/screens/style.png");
    }

    static void compare(String name, String reference) throws Exception {
        BufferedImage before = ImageIO.read(new File(reference));
        BufferedImage after = ImageIO.read(new File("app/build/screens/" + name + ".png"));
        int width = before.getWidth(), height = before.getHeight();
        if (after.getWidth() != width || after.getHeight() != height) {
            throw new AssertionError(name + " dimensions changed");
        }
        int changed = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int a = before.getRGB(x, y), b = after.getRGB(x, y);
                if (a == b) continue;
                for (int shift = 0; shift < 32; shift += 8) {
                    if (Math.abs(((a >> shift) & 255) - ((b >> shift) & 255)) > 32) {
                        changed++;
                        break;
                    }
                }
            }
        }
        double fraction = changed / (double) (width * height);
        System.out.printf("%s %.3f%% changed%n", name, fraction * 100);
        if (fraction > 0.01) throw new AssertionError("Review " + name + " before updating its baseline");
    }
}
