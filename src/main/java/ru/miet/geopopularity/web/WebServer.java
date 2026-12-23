package ru.miet.geopopularity.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import ru.miet.geopopularity.util.MarketplaceCsvRepository;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

public class WebServer {

    public static final int DEFAULT_PORT = 8080;
    public static final String LOCAL_URL = "http://localhost:" + DEFAULT_PORT + "/";
    private static final int INITIAL_BATCH_SIZE = 500;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final List<Map<String, Object>> cities;
    private final List<Map<String, Object>> products;
    private final GeneratedBatchStore batchStore;
    private final String htmlPage;
    private final HttpServer server;

    public WebServer(int port) throws IOException {
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.cities = loadCsv(Path.of("data", "cities.csv"));
        this.products = loadCsv(Path.of("data", "products.csv"));
        this.batchStore = GeneratedBatchStore.getInstance();
        if (!batchStore.hasBatch()) {
            batchStore.publish(MarketplaceCsvRepository.loadBatch(
                    Path.of("data", "traffic.csv"),
                    Path.of("data", "telemetry.csv"),
                    Path.of("data", "products.csv"),
                    INITIAL_BATCH_SIZE
            ));
        }

        // Загружаем HTML из ресурсов
        this.htmlPage = loadResourceHtml("web/index.html");

        server.createContext("/", this::handleRoot);
        server.createContext("/api/cities", this::handleApiCities);
        server.createContext("/api/traffic", this::handleApiTraffic);
        server.createContext("/api/products", this::handleApiProducts);
        server.createContext("/api/telemetry", this::handleApiTelemetry);
        server.createContext("/api/stats", this::handleApiStats);
        server.createContext("/api/heatmap", this::handleApiHeatmap);
        server.setExecutor(null);
    }

    public void start() {
        server.start();
        int port = server.getAddress().getPort();
        System.out.println("\n========================================");
        System.out.println("  🌐  Сайт доступен на http://localhost:" + port);
        System.out.println("========================================\n");
    }

    public void stop() {
        server.stop(0);
    }

    // ==================== Handlers ====================

    private void handleRoot(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            send405(exchange);
            return;
        }
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/") || path.isEmpty()) {
            sendHtml(exchange, htmlPage);
        } else {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        }
    }

    private void handleApiCities(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) { send405(exchange); return; }
        ArrayNode arr = MAPPER.createArrayNode();
        for (Map<String, Object> c : cities) {
            ObjectNode n = MAPPER.createObjectNode();
            n.put("name", str(c, "city"));
            n.put("region", str(c, "region"));
            n.put("lat", dbl(c, "latitude"));
            n.put("lon", dbl(c, "longitude"));
            n.put("population", intVal(c, "population"));
            arr.add(n);
        }
        sendJson(exchange, arr);
    }

    private void handleApiTraffic(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) { send405(exchange); return; }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
        List<Map<String, Object>> filtered = filterByDate(batchStore.getCurrentBatch().trafficRows(), params);
        ArrayNode arr = MAPPER.createArrayNode();
        for (Map<String, Object> r : filtered) {
            ObjectNode n = MAPPER.createObjectNode();
            n.put("timestamp", str(r, "timestamp"));
            n.put("city", str(r, "city"));
            n.put("region", str(r, "region"));
            n.put("lat", dbl(r, "latitude"));
            n.put("lon", dbl(r, "longitude"));
            n.put("traffic_volume", intVal(r, "traffic_volume"));
            arr.add(n);
        }
        sendJson(exchange, arr);
    }

    private void handleApiProducts(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) { send405(exchange); return; }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
        List<Map<String, Object>> filtered = products;
        String cat = params.get("category");
        String season = params.get("season");
        if (cat != null && !cat.isEmpty()) {
            filtered = filtered.stream().filter(p -> cat.equals(str(p, "category"))).collect(Collectors.toList());
        }
        if (season != null && !season.isEmpty()) {
            filtered = filtered.stream().filter(p -> season.equals(str(p, "season"))).collect(Collectors.toList());
        }
        ArrayNode arr = MAPPER.createArrayNode();
        for (Map<String, Object> r : filtered) {
            ObjectNode n = MAPPER.createObjectNode();
            n.put("product_id", str(r, "product_id"));
            n.put("product_name", str(r, "product_name"));
            n.put("category", str(r, "category"));
            n.put("shop_id", str(r, "shop_id"));
            n.put("shop_name", str(r, "shop_name"));
            n.put("price", dbl(r, "price"));
            n.put("season", str(r, "season"));
            arr.add(n);
        }
        sendJson(exchange, arr);
    }

    private void handleApiTelemetry(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) { send405(exchange); return; }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
        List<Map<String, Object>> filtered = filterByDate(batchStore.getCurrentBatch().telemetryRows(), params);
        ArrayNode arr = MAPPER.createArrayNode();
        for (Map<String, Object> r : filtered) {
            ObjectNode n = MAPPER.createObjectNode();
            n.put("timestamp", str(r, "timestamp"));
            n.put("ip_address", str(r, "ip_address"));
            n.put("product_id", str(r, "product_id"));
            n.put("shop_id", str(r, "shop_id"));
            n.put("action", str(r, "action"));
            n.put("quantity", intVal(r, "quantity"));
            arr.add(n);
        }
        sendJson(exchange, arr);
    }

    private void handleApiStats(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) { send405(exchange); return; }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
        MarketplaceCsvRepository.BatchData batch = batchStore.getCurrentBatch();
        List<Map<String, Object>> ft = filterByDate(batch.trafficRows(), params);
        List<Map<String, Object>> fte = filterByDate(batch.telemetryRows(), params);

        ObjectNode stats = MAPPER.createObjectNode();
        stats.put("batch_size", batch.packets().size());
        stats.put("batch_version", batchStore.getVersion());
        String batchMinDate = batch.trafficRows().stream()
                .map(row -> str(row, "timestamp"))
                .filter(timestamp -> !timestamp.isBlank())
                .map(timestamp -> timestamp.substring(0, 10))
                .min(String::compareTo)
                .orElse(null);
        String batchMaxDate = batch.trafficRows().stream()
                .map(row -> str(row, "timestamp"))
                .filter(timestamp -> !timestamp.isBlank())
                .map(timestamp -> timestamp.substring(0, 10))
                .max(String::compareTo)
                .orElse(null);
        if (batchMinDate != null) stats.put("batch_min_date", batchMinDate);
        if (batchMaxDate != null) stats.put("batch_max_date", batchMaxDate);
        stats.put("total_traffic_events", ft.size());
        stats.put("total_interactions", fte.size());

        long views = fte.stream().filter(t -> "product_views".equals(str(t, "action"))).count();
        long carts = fte.stream().filter(t -> "cart_additions".equals(str(t, "action"))).count();
        long orders = fte.stream().filter(t -> "orders".equals(str(t, "action"))).count();
        stats.put("views", views);
        stats.put("cart_additions", carts);
        stats.put("orders", orders);

        // Top cities by traffic
        Map<String, Integer> cityTraffic = new LinkedHashMap<>();
        for (Map<String, Object> r : ft) {
            cityTraffic.merge(str(r, "city"), intVal(r, "traffic_volume"), Integer::sum);
        }
        ArrayNode topCities = MAPPER.createArrayNode();
        cityTraffic.entrySet().stream()
            .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
            .limit(20).forEach(e -> {
                ObjectNode n = MAPPER.createObjectNode();
                n.put("city", e.getKey());
                n.put("volume", e.getValue());
                topCities.add(n);
            });
        stats.set("top_cities_by_traffic", topCities);

        // Shop revenue
        Map<String, Double> shopRevenue = new LinkedHashMap<>();
        for (Map<String, Object> r : fte) {
            if ("orders".equals(str(r, "action"))) {
                String shopId = str(r, "shop_id");
                String prodId = str(r, "product_id");
                int qty = intVal(r, "quantity");
                double price = findPrice(prodId, shopId);
                shopRevenue.merge(shopId, price * qty, Double::sum);
            }
        }
        ArrayNode shopArr = MAPPER.createArrayNode();
        shopRevenue.entrySet().stream()
            .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
            .forEach(e -> {
                ObjectNode n = MAPPER.createObjectNode();
                n.put("shop_id", e.getKey());
                n.put("shop_name", findShopName(e.getKey()));
                n.put("revenue", e.getValue());
                shopArr.add(n);
            });
        stats.set("shop_revenue", shopArr);

        // Category actions
        Map<String, int[]> catActions = new LinkedHashMap<>();
        for (Map<String, Object> r : fte) {
            String prodId = str(r, "product_id");
            String action = str(r, "action");
            String cat = findCategory(prodId);
            if (cat != null) {
                int[] c = catActions.computeIfAbsent(cat, k -> new int[3]);
                if ("product_views".equals(action)) c[0]++;
                else if ("cart_additions".equals(action)) c[1]++;
                else if ("orders".equals(action)) c[2]++;
            }
        }
        ArrayNode catArr = MAPPER.createArrayNode();
        catActions.forEach((k, v) -> {
            ObjectNode n = MAPPER.createObjectNode();
            n.put("category", k);
            n.put("views", v[0]);
            n.put("carts", v[1]);
            n.put("orders", v[2]);
            catArr.add(n);
        });
        stats.set("category_actions", catArr);

        // Daily stats
        Map<String, int[]> daily = new TreeMap<>();
        for (Map<String, Object> r : ft) {
            String day = str(r, "timestamp").substring(0, 10);
            int[] c = daily.computeIfAbsent(day, k -> new int[2]);
            c[0] += intVal(r, "traffic_volume");
            c[1]++;
        }
        ArrayNode dailyArr = MAPPER.createArrayNode();
        daily.forEach((k, v) -> {
            ObjectNode n = MAPPER.createObjectNode();
            n.put("date", k);
            n.put("traffic_volume", v[0]);
            n.put("events", v[1]);
            dailyArr.add(n);
        });
        stats.set("daily_stats", dailyArr);

        // Categories and seasons
        ArrayNode cats = MAPPER.createArrayNode();
        products.stream().map(p -> str(p, "category")).distinct().forEach(cats::add);
        stats.set("categories", cats);

        ArrayNode seasons = MAPPER.createArrayNode();
        products.stream().map(p -> str(p, "season")).distinct().forEach(seasons::add);
        stats.set("seasons", seasons);

        // Date range
        String minD = ft.stream().map(r -> str(r, "timestamp")).min(String::compareTo).orElse("");
        String maxD = ft.stream().map(r -> str(r, "timestamp")).max(String::compareTo).orElse("");
        stats.put("min_date", minD.isEmpty() ? "" : minD.substring(0, 10));
        stats.put("max_date", maxD.isEmpty() ? "" : maxD.substring(0, 10));

        sendJson(exchange, stats);
    }

    private void handleApiHeatmap(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) { send405(exchange); return; }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getQuery());
        List<Map<String, Object>> ft = filterByDate(batchStore.getCurrentBatch().trafficRows(), params);

        Map<String, double[]> cityMap = new LinkedHashMap<>();
        Map<String, String> cityRegions = new LinkedHashMap<>();
        for (Map<String, Object> r : ft) {
            String city = str(r, "city");
            double lat = dbl(r, "latitude");
            double lon = dbl(r, "longitude");
            int vol = intVal(r, "traffic_volume");
            double[] d = cityMap.computeIfAbsent(city, k -> new double[]{lat, lon, 0, 0});
            cityRegions.putIfAbsent(city, str(r, "region"));
            d[2] += vol;
            d[3]++;
        }

        ArrayNode arr = MAPPER.createArrayNode();
        for (Map.Entry<String, double[]> e : cityMap.entrySet()) {
            ObjectNode n = MAPPER.createObjectNode();
            n.put("city", e.getKey());
            n.put("region", cityRegions.getOrDefault(e.getKey(), ""));
            n.put("lat", e.getValue()[0]);
            n.put("lon", e.getValue()[1]);
            n.put("traffic_volume", (int) e.getValue()[2]);
            n.put("event_count", (int) e.getValue()[3]);
            arr.add(n);
        }
        sendJson(exchange, arr);
    }

    // ==================== Utilities ====================

    private List<Map<String, Object>> loadCsv(Path path) throws IOException {
        return loadCsvInternal(path, false);
    }

    private List<Map<String, Object>> loadCsvQuoted(Path path) throws IOException {
        return loadCsvInternal(path, true);
    }

    private List<Map<String, Object>> loadCsvInternal(Path path, boolean handleQuotes) throws IOException {
        List<Map<String, Object>> result = new ArrayList<>();
        try (BufferedReader br = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String header = br.readLine();
            if (header == null) return result;
            String[] headers = header.split(",", -1);
            String line;
            while ((line = br.readLine()) != null) {
                String[] parts = handleQuotes ? parseCsvLine(line) : line.split(",", -1);
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 0; i < headers.length && i < parts.length; i++) {
                    row.put(headers[i].trim(), parts[i].trim());
                }
                result.add(row);
            }
        }
        return result;
    }

    private String[] parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    sb.append('"'); i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (c == ',' && !inQuotes) {
                fields.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        fields.add(sb.toString());
        return fields.toArray(new String[0]);
    }

    private List<Map<String, Object>> filterByDate(List<Map<String, Object>> data, Map<String, String> params) {
        String from = params.get("from");
        String to = params.get("to");
        if ((from == null || from.isEmpty()) && (to == null || to.isEmpty())) return data;
        return data.stream().filter(r -> {
            String d = str(r, "timestamp").substring(0, 10);
            if (from != null && !from.isEmpty() && d.compareTo(from) < 0) return false;
            if (to != null && !to.isEmpty() && d.compareTo(to) > 0) return false;
            return true;
        }).collect(Collectors.toList());
    }

    private double findPrice(String prodId, String shopId) {
        for (Map<String, Object> p : products) {
            if (prodId.equals(str(p, "product_id")) && shopId.equals(str(p, "shop_id"))) {
                return dbl(p, "price");
            }
        }
        return 0;
    }

    private String findShopName(String shopId) {
        for (Map<String, Object> p : products) {
            if (shopId.equals(str(p, "shop_id"))) return str(p, "shop_name");
        }
        return shopId;
    }

    private String findCategory(String prodId) {
        for (Map<String, Object> p : products) {
            if (prodId.equals(str(p, "product_id"))) return str(p, "category");
        }
        return null;
    }

    private Map<String, String> parseQuery(String query) {
        Map<String, String> params = new HashMap<>();
        if (query == null || query.isEmpty()) return params;
        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            if (parts.length == 2) {
                params.put(parts[0], java.net.URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
            }
        }
        return params;
    }

    private String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? "" : v.toString();
    }

    private double dbl(Map<String, Object> m, String k) {
        try { return Double.parseDouble(str(m, k)); } catch (Exception e) { return 0; }
    }

    private int intVal(Map<String, Object> m, String k) {
        try { return Integer.parseInt(str(m, k)); } catch (Exception e) { return 0; }
    }

    private String loadResourceHtml(String path) throws IOException {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(path)) {
            if (is == null) throw new IOException("Resource not found: " + path);
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void sendJson(HttpExchange exchange, Object data) throws IOException {
        byte[] bytes = MAPPER.writeValueAsBytes(data);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void sendHtml(HttpExchange exchange, String html) throws IOException {
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void send405(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(405, -1);
        exchange.close();
    }

    public static void main(String[] args) {
        int port = DEFAULT_PORT;
        if (args.length > 0) {
            try { port = Integer.parseInt(args[0]); }
            catch (NumberFormatException e) { System.err.println("Неверный порт, использую " + DEFAULT_PORT); }
        }
        try {
            WebServer server = new WebServer(port);
            server.start();
            try {
                String os = System.getProperty("os.name").toLowerCase();
                if (os.contains("mac")) Runtime.getRuntime().exec("open http://localhost:" + port);
                else if (os.contains("win")) Runtime.getRuntime().exec("cmd /c start http://localhost:" + port);
                else if (os.contains("linux")) Runtime.getRuntime().exec("xdg-open http://localhost:" + port);
            } catch (Exception e) {
                System.out.println("Откройте в браузере: http://localhost:" + port);
            }
            System.out.println("Откройте в браузере: http://localhost:" + port);
            System.out.println("Нажмите Ctrl+C для остановки");
        } catch (IOException e) {
            System.err.println("Ошибка запуска сервера: " + e.getMessage());
            e.printStackTrace();
        }
    }
}
