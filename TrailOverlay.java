package chaos;

import javax.swing.JPanel;
import javax.swing.JWindow;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsDevice;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;

/**
 * Camada transparente que cobre UM monitor, fica sempre no topo, não aparece na barra de tarefas
 * e deixa os cliques passarem (click-through). Desenha os rastros por cima de qualquer janela.
 */
final class TrailOverlay extends JWindow {
    private final Rectangle screen;
    private final GraphicsConfiguration gc;

    TrailOverlay(GraphicsConfiguration gc, TrailEmitter[] emitters) {
        super(gc);
        this.gc = gc;
        this.screen = gc.getBounds();
        setAlwaysOnTop(true);
        setFocusableWindowState(false);
        setBackground(new Color(0, 0, 0, 0));

        JPanel canvas = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setComposite(AlphaComposite.Clear);                 // limpa o quadro anterior
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setComposite(AlphaComposite.SrcOver);
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g2.translate(-screen.x, -screen.y);                    // coordenadas globais da tela
                long now = System.nanoTime();
                for (TrailEmitter e : emitters) e.paint(g2, now);
                g2.dispose();
            }
        };
        canvas.setOpaque(false);
        setContentPane(canvas);
        setBounds(screen);
    }

    /** Exibe a camada. Se não for possível torná-la click-through, NÃO a exibe (para não bloquear o mouse). */
    boolean display() {
        GraphicsDevice dev = gc.getDevice();
        if (!dev.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)) {
            return false;
        }
        setVisible(true);
        if (WinNative.makeClickThrough(this)) return true;
        dispose();
        return false;
    }
}
