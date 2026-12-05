import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import javax.imageio.ImageIO;

/**
 * Draws the desktop, iOS and LG TV icons: the eye from Android's ic_launcher_foreground on the
 * same dark background. The desktop gets a macOS-style rounded square as icon.png, icon.ico and
 * icon.icns; the TV app a full square it shapes itself, as icon.png and largeIcon.png. iOS gets
 * a square with depth, plus the dark and tinted ones iOS 18 asks for, and the layers iOS 26's
 * Liquid Glass lights itself (AppIcon.icon).
 *
 * <pre>java tools/icons/DesktopIcons.java</pre>
 */
public class DesktopIcons {
    static final Color BACKGROUND = new Color(0x11, 0x11, 0x11);
    static final Color EYE = new Color(0xFF, 0xB3, 0x00);

    /** The eye's scale on iOS, as on the square it had: 640 of the 1024 across. */
    static final double ICON_EYE = 20;

    public static void main(String[] args) throws Exception {
        File desktop = new File("desktopApp/icons");
        desktop.mkdirs();
        ImageIO.write(draw(1024), "png", new File(desktop, "icon.png"));
        writeIco(new File(desktop, "icon.ico"), 16, 24, 32, 48, 64, 128, 256);
        writeIcns(new File(desktop, "icon.icns"));
        File ios = new File("iosApp/iosApp/Assets.xcassets/AppIcon.appiconset");
        ImageIO.write(drawIos(), "png", new File(ios, "icon.png"));
        ImageIO.write(drawIosDark(), "png", new File(ios, "icon-dark.png"));
        ImageIO.write(drawIosTinted(), "png", new File(ios, "icon-tinted.png"));
        File layers = new File("iosApp/iosApp/AppIcon.icon/Assets");
        layers.mkdirs();
        ImageIO.write(drawLayer(lens()), "png", new File(layers, "lens.png"));
        ImageIO.write(drawLayer(pupil()), "png", new File(layers, "pupil.png"));
        File tv = new File("tvApp/pkg");
        ImageIO.write(drawSquare(80), "png", new File(tv, "icon.png"));
        ImageIO.write(drawSquare(130), "png", new File(tv, "largeIcon.png"));
    }

    static BufferedImage draw(int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = start(image, size);
        // Apple's grid: an 824 square with rounded corners, centred on a 1024 canvas.
        g.setColor(BACKGROUND);
        g.fill(new RoundRectangle2D.Double(100, 100, 824, 824, 370, 370));
        g.setColor(new Color(255, 255, 255, 24));
        g.setStroke(new BasicStroke(4));
        g.draw(new RoundRectangle2D.Double(102, 102, 820, 820, 366, 366));
        // About 55% of the square across.
        eye(g, 14);
        g.dispose();
        return image;
    }

    static BufferedImage drawSquare(int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = start(image, size);
        g.setColor(BACKGROUND);
        g.fillRect(0, 0, 1024, 1024);
        eye(g, 20);
        g.dispose();
        return image;
    }

    /** Lit from above, like the icons around it: a raised background, a glowing, shaded eye. */
    static BufferedImage drawIos() {
        BufferedImage image = new BufferedImage(1024, 1024, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = start(image, 1024);
        g.setPaint(new GradientPaint(0, 0, new Color(0x34, 0x34, 0x3A), 0, 1024, new Color(0x08, 0x08, 0x0A)));
        g.fillRect(0, 0, 1024, 1024);
        g.setPaint(new RadialGradientPaint(512, 512, 460, new float[] {0, 1}, new Color[] {new Color(255, 179, 0, 72), new Color(255, 179, 0, 0)}));
        g.fillRect(0, 0, 1024, 1024);
        litEye(g);
        g.dispose();
        return image;
    }

    /** On nothing: iOS puts its own dark background behind it. */
    static BufferedImage drawIosDark() {
        BufferedImage image = new BufferedImage(1024, 1024, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = start(image, 1024);
        litEye(g);
        g.dispose();
        return image;
    }

    /** Grey on black: iOS tints it by brightness. */
    static BufferedImage drawIosTinted() {
        BufferedImage image = new BufferedImage(1024, 1024, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = start(image, 1024);
        g.setPaint(new GradientPaint(0, 192, Color.WHITE, 0, 832, new Color(0xB0, 0xB0, 0xB0)));
        g.scale(ICON_EYE, ICON_EYE);
        g.translate(512 / ICON_EYE - 24, 512 / ICON_EYE - 24);
        Area eye = lens();
        eye.add(pupil());
        g.fill(eye);
        g.dispose();
        return image;
    }

    /** One part of the eye alone, for Liquid Glass to give it its depth and light. */
    static BufferedImage drawLayer(Area shape) {
        BufferedImage image = new BufferedImage(1024, 1024, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = start(image, 1024);
        g.setColor(EYE);
        g.translate(512, 512);
        g.scale(ICON_EYE, ICON_EYE);
        g.translate(-24, -24);
        g.fill(shape);
        g.dispose();
        return image;
    }

    /** The eye in light from above, on a soft shadow. */
    static void litEye(Graphics2D g) {
        g.translate(512, 512);
        g.scale(ICON_EYE, ICON_EYE);
        g.translate(-24, -24);
        Area eye = lens();
        eye.add(pupil());
        for (int i = 6; i >= 1; i--) {
            g.setColor(new Color(0, 0, 0, 22));
            g.fill(eye.createTransformedArea(AffineTransform.getTranslateInstance(0, i * 0.18)));
        }
        g.setPaint(new GradientPaint(0, 14, new Color(0xFF, 0xD7, 0x40), 0, 34, new Color(0xFF, 0x8F, 0x00)));
        g.fill(eye);
    }

    /** Drawing in a 1024 square, whatever the image's size. */
    static Graphics2D start(BufferedImage image, int size) {
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 1024.0, size / 1024.0);
        return g;
    }

    /** The eye's 48-unit viewport, centred, its 32-unit width drawn [scale] times over. */
    static void eye(Graphics2D g, double scale) {
        g.translate(512, 512);
        g.scale(scale, scale);
        g.translate(-24, -24);
        g.setColor(EYE);
        Area eye = lens();
        eye.add(pupil());
        g.fill(eye);
    }

    /** The eye's outline, with the ring around the pupil cut out. */
    static Area lens() {
        Path2D lens = new Path2D.Double();
        lens.moveTo(24, 14);
        lens.curveTo(15, 14, 8, 24, 8, 24);
        lens.curveTo(8, 24, 15, 34, 24, 34);
        lens.curveTo(33, 34, 40, 24, 40, 24);
        lens.curveTo(40, 24, 33, 14, 24, 14);
        lens.closePath();
        Area eye = new Area(lens);
        eye.subtract(new Area(new Ellipse2D.Double(18, 18, 12, 12)));
        return eye;
    }

    static Area pupil() {
        return new Area(new Ellipse2D.Double(21, 21, 6, 6));
    }

    static byte[] png(int size) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(draw(size), "png", bytes);
        return bytes.toByteArray();
    }

    /** An ICO whose entries are PNGs, which Windows Vista and later read. */
    static void writeIco(File file, int... sizes) throws IOException {
        byte[][] images = new byte[sizes.length][];
        for (int i = 0; i < sizes.length; i++) images[i] = png(sizes[i]);
        int offset = 6 + 16 * sizes.length;
        int total = offset;
        for (byte[] image : images) total += image.length;
        ByteBuffer ico = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        ico.putShort((short) 0).putShort((short) 1).putShort((short) sizes.length);
        for (int i = 0; i < sizes.length; i++) {
            int size = sizes[i] >= 256 ? 0 : sizes[i];
            ico.put((byte) size).put((byte) size).put((byte) 0).put((byte) 0);
            ico.putShort((short) 1).putShort((short) 32).putInt(images[i].length).putInt(offset);
            offset += images[i].length;
        }
        for (byte[] image : images) ico.put(image);
        Files.write(file.toPath(), ico.array());
    }

    /** Through macOS's iconutil, from the iconset it expects. */
    static void writeIcns(File file) throws Exception {
        File set = Files.createTempDirectory("vigil").resolve("icon.iconset").toFile();
        set.mkdirs();
        for (int size : new int[] {16, 32, 128, 256, 512}) {
            ImageIO.write(draw(size), "png", new File(set, "icon_" + size + "x" + size + ".png"));
            ImageIO.write(draw(size * 2), "png", new File(set, "icon_" + size + "x" + size + "@2x.png"));
        }
        Process process = new ProcessBuilder("iconutil", "-c", "icns", set.getPath(), "-o", file.getPath()).inheritIO().start();
        if (process.waitFor() != 0) throw new IOException("iconutil failed");
    }
}
