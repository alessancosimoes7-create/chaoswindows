package chaos;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.GraphicsDevice;
import java.awt.KeyboardFocusManager;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Orquestra tudo: janelas, rastros, música, navegador e encerramento.
 * Um ÚNICO temporizador (~60 Hz) move as janelas, lê o mouse e atualiza os rastros.
 */
final class ChaosApp {
    private final List<BouncingWindow> windows = new ArrayList<>();
    private final List<TrailOverlay> overlays = new ArrayList<>();

    private final TrailEmitter trail67 = new TrailEmitter(26, -24, -24,
        Config.TRAIL_MAX_PARTICLES, Config.TRAIL_LIFETIME_MS);
    private final TrailEmitter trail42 = new TrailEmitter(31, 24, 24,
        Config.TRAIL_MAX_PARTICLES, Config.TRAIL_LIFETIME_MS);

    private final MusicPlayer music = new MusicPlayer();
    private final AtomicBoolean closing = new AtomicBoolean();
    private final ExecutorService loader = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "carregar-imagens");
        t.setDaemon(true);
        return t;
    });

    private Timer timer;
    private Rectangle[] areas;
    private long lastNs;
    private int tickCount, lastLive, pendingWindows = Config.WINDOW_COUNT;
    private boolean prevCtrlC;

    /** Deve ser chamado na thread da interface (EDT). */
    void start() {
        // Garante que a música pare mesmo se o processo for morto (ex.: Ctrl+C no terminal).
        Runtime.getRuntime().addShutdownHook(new Thread(music::stop, "parar-musica"));

        areas = Screens.allUsable();
        installFocusedCtrlC();
        createOverlays();
        music.start();
        BrowserLauncher.openSearch(Config.SEARCH_TEXT);
        loadImagesInBackground();

        lastNs = System.nanoTime();
        timer = new Timer(Config.FRAME_DELAY_MS, e -> tick());
        timer.setCoalesce(true);
        timer.start();
    }

    // ---------------------------------------------------------------- carregamento

    private void loadImagesInBackground() {
        for (int i = 0; i < Config.WINDOW_COUNT; i++) {
            final int idx = i;
            loader.submit(() -> {
                try {
                    BufferedImage raw = ImageLoader.load("janela" + (idx + 1),
                        Config.WINDOW_IMAGE_URLS[idx], "Janela " + (idx + 1), false);
                    BufferedImage img = ImageLoader.scaleToMaxSide(raw, Config.WINDOW_MAX_SIDE);
                    SwingUtilities.invokeLater(() -> addWindow(idx, img));
                } catch (Throwable t) {
                    System.out.println("[Janela " + (idx + 1) + "] erro: " + t);
                    SwingUtilities.invokeLater(() -> pendingWindows--);
                }
            });
        }
        loadTrail("67", Config.TRAIL_67_URL, trail67);
        loadTrail("42", Config.TRAIL_42_URL, trail42);
    }

    private void loadTrail(String name, String url, TrailEmitter emitter) {
        loader.submit(() -> {
            try {
                BufferedImage raw = ImageLoader.load(name, url, name, true);
                BufferedImage img = ImageLoader.scaleToMaxSide(raw, Config.TRAIL_IMAGE_SIZE);
                SwingUtilities.invokeLater(() -> emitter.setImage(img));
            } catch (Throwable t) {
                System.out.println("[Rastro " + name + "] erro: " + t);
            }
        });
    }

    private void addWindow(int idx, BufferedImage img) {
        pendingWindows--;
        if (closing.get()) return;
        int monitors = Screens.count();
        int monitor = idx % monitors;
        int slots = (Config.WINDOW_COUNT - monitor + monitors - 1) / monitors;   // janelas neste monitor
        int slot = idx / monitors;
        BouncingWindow w = new BouncingWindow(this, idx, monitor, img,
            areas[monitor % areas.length], slot, slots);
        windows.add(w);
        w.show();
    }

    private void createOverlays() {
        TrailEmitter[] emitters = { trail67, trail42 };
        for (GraphicsDevice d : Screens.devices()) {
            try {
                TrailOverlay o = new TrailOverlay(d.getDefaultConfiguration(), emitters);
                if (o.display()) overlays.add(o);
            } catch (Throwable t) {
                System.out.println("[Rastro] Falha ao criar camada transparente: " + t);
            }
        }
        if (overlays.isEmpty()) {
            System.out.println("[Rastro] Camada transparente indisponível: rastros desativados.");
        }
    }

    // ---------------------------------------------------------------- loop principal

    private void tick() {
        long now = System.nanoTime();
        double dt = Math.min(0.05, (now - lastNs) / 1e9);
        lastNs = now;

        if (Config.GLOBAL_CTRL_C) {
            boolean cc = WinNative.ctrlCDown();
            if (cc && !prevCtrlC) { shutdown(); return; }
            prevCtrlC = cc;
        }

        PointerInfo pi = MouseInfo.getPointerInfo();
        Point mouse = pi == null ? null : pi.getLocation();
        boolean left = WinNative.leftMouseDown();

        if (tickCount++ % 120 == 0) areas = Screens.allUsable();   // reage a troca de monitor/resolução

        for (BouncingWindow w : windows) {
            w.tick(dt, mouse, left, areas[w.monitor() % areas.length]);
        }

        if (mouse != null) {
            trail67.follow(mouse.x, mouse.y, now);
            trail42.follow(mouse.x, mouse.y, now);
        }
        if (tickCount % 20 == 0) {                      // mantém os rastros acima das janelas
            for (TrailOverlay o : overlays) o.toFront();
        }
        int live = trail67.prune(now) + trail42.prune(now);
        if (live > 0 || lastLive > 0) {                // sem partículas = sem repintar (CPU ~0)
            for (TrailOverlay o : overlays) o.repaint();
        }
        lastLive = live;
    }

    // ---------------------------------------------------------------- encerramento

    private void installFocusedCtrlC() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(e -> {
            if (e.getID() == KeyEvent.KEY_PRESSED && e.getKeyCode() == KeyEvent.VK_C && e.isControlDown()) {
                shutdown();
            }
            return false;   // não consome a tecla
        });
    }

    void onWindowClosed(BouncingWindow w) {
        if (Config.X_BUTTON_CLOSES) shutdown();
        // caso contrário o X é ignorado: use Ctrl+C ou o Gerenciador de Tarefas (javaw.exe / java.exe)
    }

    /** Para tudo e encerra o processo Java. Seguro chamar várias vezes. */
    void shutdown() {
        if (!closing.compareAndSet(false, true)) return;
        if (timer != null) timer.stop();
        music.stop();
        loader.shutdownNow();
        for (BouncingWindow w : windows) w.dispose();
        for (TrailOverlay o : overlays) o.dispose();
        System.exit(0);
    }
}
