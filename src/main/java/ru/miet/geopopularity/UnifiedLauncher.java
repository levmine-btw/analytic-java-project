package ru.miet.geopopularity;

import ru.miet.geopopularity.gui.JavaFXDashboardApp;
import ru.miet.geopopularity.web.WebServer;

/**
 * Единая точка запуска: одновременно стартует JavaFX-приложение и веб-сервер.
 * Веб-сервер работает в фоновом потоке на порту 8080,
 * JavaFX запускается в основном потоке (как требует JavaFX framework).
 */
public class UnifiedLauncher {

    private static WebServer webServer;

    public static void main(String[] args) {
        // 1. Запускаем веб-сервер в фоновом потоке
        Thread webThread = new Thread(() -> {
            try {
                webServer = new WebServer(WebServer.DEFAULT_PORT);
                webServer.start();
                System.out.println("\n========================================");
                System.out.println("  🌐  Сайт доступен на " + WebServer.LOCAL_URL);
                System.out.println("========================================\n");
            } catch (Exception e) {
                System.err.println("[Web] Ошибка запуска веб-сервера: " + e.getMessage());
                e.printStackTrace();
            }
        }, "web-server");
        webThread.setDaemon(true); // закроется когда JavaFX закроется
        webThread.start();

        // 2. Запускаем JavaFX в основном потоке
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("[Shutdown] Остановка веб-сервера...");
            if (webServer != null) {
                webServer.stop();
                System.out.println("[Shutdown] Веб-сервер остановлен");
            }
        }));

        System.out.println("[Launcher] Запуск JavaFX Dashboard...");
        JavaFXDashboardApp.main(args);
    }
}
