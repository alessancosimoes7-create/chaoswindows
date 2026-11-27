package chaos;

import java.awt.AlphaComposite;
import java.awt.Composite;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.Random;

/**
 * Um rastro do mouse. Usa um buffer circular de tamanho fixo: as partículas são reaproveitadas,
 * então a memória nunca cresce e as mais antigas somem sozinhas. Acesso apenas pela thread da interface (EDT).
 */
final class TrailEmitter {
    private final double spacing, offsetX, offsetY;
    private final int capacity;
    private final long lifetimeNs;

    private final double[] px, py, ang;
    private final long[] born;
    private final boolean[] used;
    private int head;

    private BufferedImage image;          // null enquanto carrega
    private double lastX = Double.NaN, lastY, carry;
    private final Random rnd = new Random();

    TrailEmitter(double spacing, double offsetX, double offsetY, int capacity, long lifetimeMs) {
        this.spacing = spacing;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        this.capacity = capacity;
        this.lifetimeNs = lifetimeMs * 1_000_000L;
        px = new double[capacity];
        py = new double[capacity];
        ang = new double[capacity];
        born = new long[capacity];
        used = new boolean[capacity];
    }

    void setImage(BufferedImage img) { this.image = img; }

    /** Informa a posição atual do cursor; cria partículas ao longo do caminho percorrido. */
    void follow(double mx, double my, long now) {
        if (image == null || Double.isNaN(lastX)) {
            lastX = mx;
            lastY = my;
            return;
        }
        double dx = mx - lastX, dy = my - lastY;
        double dist = Math.hypot(dx, dy);
        if (dist < 0.5) return;

        double d = spacing - carry;
        int spawned = 0;
        while (d <= dist && spawned < capacity) {
            double t = d / dist;
            spawn(lastX + dx * t, lastY + dy * t, now);
            d += spacing;
            spawned++;
        }
        carry = dist - (d - spacing);
        if (carry < 0 || spawned == capacity) carry = 0;
        lastX = mx;
        lastY = my;
    }

    private void spawn(double x, double y, long now) {
        px[head] = x + offsetX;
        py[head] = y + offsetY;
        ang[head] = (rnd.nextDouble() - 0.5) * 0.6;
        born[head] = now;
        used[head] = true;
        head = (head + 1) % capacity;
    }

    /** Remove partículas vencidas e devolve quantas continuam vivas. */
    int prune(long now) {
        int live = 0;
        for (int i = 0; i < capacity; i++) {
            if (!used[i]) continue;
            if (now - born[i] >= lifetimeNs) used[i] = false; else live++;
        }
        return live;
    }

    /** Desenha em coordenadas globais da tela (o Graphics já vem transladado). */
    void paint(Graphics2D g, long now) {
        BufferedImage img = image;
        if (img == null) return;
        int iw = img.getWidth(), ih = img.getHeight();
        Composite oldC = g.getComposite();
        AffineTransform oldT = g.getTransform();
        for (int i = 0; i < capacity; i++) {
            if (!used[i]) continue;
            double t = (double) (now - born[i]) / lifetimeNs;
            if (t < 0 || t >= 1) continue;
            float alpha = (float) Math.pow(1 - t, 1.5);        // desaparece gradualmente
            double s = 1.0 - 0.45 * t;                          // e encolhe um pouco
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
            g.setTransform(oldT);
            g.translate(px[i], py[i]);
            g.rotate(ang[i]);
            g.scale(s, s);
            g.drawImage(img, -iw / 2, -ih / 2, null);
        }
        g.setTransform(oldT);
        g.setComposite(oldC);
    }
}
