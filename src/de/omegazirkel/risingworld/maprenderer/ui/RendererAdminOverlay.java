package de.omegazirkel.risingworld.maprenderer.ui;

import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import de.omegazirkel.risingworld.maprenderer.PluginSettings;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.History;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Metric;
import de.omegazirkel.risingworld.tools.I18n;
import de.omegazirkel.risingworld.tools.settings.PlayerPluginAdminSettings;
import de.omegazirkel.risingworld.tools.ui.AdminPluginSettingsPanel;
import de.omegazirkel.risingworld.tools.ui.BasePluginOverlayWithTabs;
import de.omegazirkel.risingworld.tools.ui.OZUIElement;
import net.risingworld.api.callbacks.Callback;
import net.risingworld.api.objects.Player;
import net.risingworld.api.ui.UIElement;
import net.risingworld.api.ui.UILabel;
import net.risingworld.api.ui.style.Pivot;
import net.risingworld.api.ui.style.TextAnchor;
import net.risingworld.api.ui.style.Unit;

final class RendererAdminOverlay extends BasePluginOverlayWithTabs {
    static final int MAX_POINTS = 60;
    private static final int METRICS_PER_PAGE = 3;
    private static final Metric[] METRICS = {
        Metric.TILES_PER_MINUTE, Metric.ONLINE_PLAYERS, Metric.PROCESS_CPU_PERCENT,
        Metric.WORKER_CPU_MS, Metric.SYSTEM_CPU_PERCENT, Metric.GAME_TICK_MS,
        Metric.HEAP_USED_MIB, Metric.HEAP_COMMITTED_MIB, Metric.GC_MS,
        Metric.TERRAIN_TILES, Metric.SATELLITE_TILES, Metric.PYRAMID_TILES,
        Metric.PENDING_WORK, Metric.ACTIVE_RENDER_MS, Metric.GC_COUNT,
        Metric.RENDER_AVG_MS, Metric.RENDER_P95_MS, Metric.RENDER_MAX_MS,
        Metric.HTTP_REQUESTS_PER_MINUTE, Metric.HTTP_MIB, Metric.HTTP_REQUESTS,
        Metric.HTTP_AVG_MS, Metric.HTTP_P95_MS, Metric.HTTP_304,
        Metric.RENDER_ERRORS, Metric.RENDER_RETRIES, Metric.HTTP_ERRORS
    };
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm 'UTC'")
            .withZone(ZoneOffset.UTC);

    private enum Section { STATUS, SETTINGS, PERFORMANCE }
    private enum Range { HOUR, DAY, RETENTION }

    private record Query(Range range, Instant from, Instant to) {
        static Query forRange(Range range, int retentionDays) {
            Instant now = Instant.now();
            Duration window = switch (range) {
                case HOUR -> Duration.ofHours(1);
                case DAY -> Duration.ofDays(1);
                case RETENTION -> Duration.ofDays(retentionDays);
            };
            return new Query(range, now.minus(window), now);
        }
    }

    private final Consumer<Runnable> enqueue;
    private final I18n i18n;
    private final PluginSettings settings;
    private final PlayerPluginAdminSettings adminSettings;
    private final RendererAdminData data;
    private final NumberFormat numberFormat;
    private Section section = Section.STATUS;
    private Range range = Range.HOUR;
    private int metricPage;
    private Query displayed;
    private Query inFlight;
    private History history;
    private boolean queryFailed;
    private volatile boolean closed;

    RendererAdminOverlay(Player player, Consumer<Runnable> enqueue, I18n i18n, PluginSettings settings,
            PlayerPluginAdminSettings adminSettings, RendererAdminData data, Callback<Player> onClose) {
        super(player, onClose);
        this.enqueue = enqueue;
        this.i18n = i18n;
        this.settings = settings;
        this.adminSettings = adminSettings;
        this.data = data;
        var language = String.valueOf(player.getSystemLanguage()).toLowerCase(Locale.ROOT);
        numberFormat = NumberFormat.getNumberInstance(language.startsWith("de") ? Locale.GERMAN : Locale.ENGLISH);
        numberFormat.setMaximumFractionDigits(2);
        rebuild();
    }

    @Override
    protected I18n t() { return i18n; }
    @Override
    protected String titleText() { return tr("title"); }
    @Override
    protected String descriptionText() { return ""; }
    @Override
    protected String legendText() { return section == Section.PERFORMANCE ? tr("legend") : ""; }

    @Override
    protected void setupTabs() {
        setupTabContainer();
        for (Section target : Section.values()) {
            addTab(tr(key(target)), 155, target == section, true, () -> {
                if (!authorized()) return;
                if (section == Section.SETTINGS && target == Section.PERFORMANCE) displayed = null;
                section = target;
                rebuild();
            });
        }
    }

    @Override
    protected void rebuild() {
        if (!authorized()) return;
        if (body != null) body.removeAllChilds();
        super.rebuild();
        switch (section) {
            case STATUS -> showStatus();
            case SETTINGS -> {
                var panel = new AdminPluginSettingsPanel(uiPlayer, adminSettings, this::rebuild);
                panel.updateUI();
                body.addChild(panel);
            }
            case PERFORMANCE -> showPerformance();
        }
    }

    private void showStatus() {
        button(body, tr("refresh"), 12, 8, 140, this::rebuild);
        RendererAdminData.Status status = data.status();
        if (status == null) {
            line(body, tr("unavailable"), 53);
            return;
        }
        int y = 52;
        y = field("state", tr("state_" + key(status.state())), y);
        y = field("reason", tr("reason_" + key(status.reason())), y);
        y = field("provider", availability(status.providerAvailable()), y);
        y = field("players", number(status.onlinePlayers()) + " / " + number(settings.maxOnlinePlayers()), y);
        y = field("throughput", number(status.tilesPerMinute()) + " / " + number(settings.tilesPerMinute()), y);
        y = field("cpu_budget", settings.workerCpuMillisPerMinute() == 0 ? tr("off")
                : number(settings.workerCpuMillisPerMinute()), y);
        y = field("pending", number(status.pendingWork()), y);
        y = field("terrain", number(status.terrainTiles()), y);
        y = field("satellite", number(status.satelliteTiles()), y);
        y = field("last_success", status.lastSuccess() == null ? tr("unavailable") : TIME.format(status.lastSuccess()), y);
        y = field("storage", number(status.publishedBytes()), y);
        y = field("http", availability(status.httpAvailable()), y);
        field("endpoint", status.mapEndpoint() == null || status.mapEndpoint().isBlank()
                ? tr("unavailable") : status.mapEndpoint(), y);
    }

    private int field(String name, String value, int y) {
        line(body, tr(name) + "  " + value, y);
        return y + 26;
    }

    private void showPerformance() {
        int x = 12;
        for (Range choice : Range.values()) {
            var pick = button(body, tr(key(choice)), x, 8, 133, () -> {
                if (range == choice) return;
                range = choice;
                displayed = null;
                history = null;
                rebuild();
            });
            styleTab(pick, range == choice, true);
            x += 138;
        }
        button(body, tr("refresh"), x, 8, 125, () -> {
            if (inFlight != null) return;
            displayed = null;
            history = null;
            rebuild();
        });
        if (displayed == null) {
            line(body, tr("loading"), 56);
            if (inFlight == null) requestHistory();
            return;
        }
        line(body, TIME.format(displayed.from()) + "  →  " + TIME.format(displayed.to()), 56);
        if (queryFailed || history.buckets().stream().allMatch(bucket -> bucket.values().isEmpty())) {
            line(body, tr(queryFailed ? "history_error" : "no_history"), 86);
            return;
        }
        int lastPage = (METRICS.length - 1) / METRICS_PER_PAGE;
        button(body, tr("previous"), 12, 82, 125, () -> {
            if (metricPage > 0) {
                metricPage--;
                rebuild();
            }
        });
        button(body, tr("next"), 147, 82, 125, () -> {
            if (metricPage < lastPage) {
                metricPage++;
                rebuild();
            }
        });
        lineAt(body, tr("charts") + "  " + (metricPage + 1) + " / " + (lastPage + 1), 288, 92);
        int start = metricPage * METRICS_PER_PAGE;
        for (int i = start; i < Math.min(start + METRICS_PER_PAGE, METRICS.length); i++) {
            drawChart(METRICS[i], 128 + (i - start) * 100);
        }
    }

    private void requestHistory() {
        Query query = Query.forRange(range, settings.statisticsRetentionDays());
        inFlight = query;
        try {
            data.history(query.from(), query.to(), MAX_POINTS).toCompletableFuture().copy()
                    .orTimeout(10, TimeUnit.SECONDS).whenComplete((result, error) -> {
                        if (!closed) enqueue.accept(() -> completeHistory(query, result, error));
                    });
        } catch (RuntimeException error) {
            enqueue.accept(() -> completeHistory(query, null, error));
        }
    }

    private void completeHistory(Query query, History result, Throwable error) {
        if (closed || inFlight != query) return;
        inFlight = null;
        if (!authorized()) return;
        if (query.range() == range) {
            displayed = query;
            history = result;
            queryFailed = error != null || result == null;
        }
        if (section == Section.PERFORMANCE) rebuild();
    }

    private void drawChart(Metric metric, int y) {
        RendererChart chart = RendererChart.from(history, metric, displayed.from(), displayed.to(), MAX_POINTS);
        Double summary = history.summary().get(metric);
        String label = tr("metric." + key(metric)) + "  ·  " + tr("summary") + " "
                + (RendererChart.isMeasured(summary) ? number(summary) : tr("unavailable"));
        line(body, label, y);
        if (chart.bars().isEmpty()) {
            line(body, tr("unavailable"), y + 27);
            return;
        }
        line(body, number(chart.upperBound()), y + 25);
        line(body, "0", y + 56);
        var plot = new OZUIElement();
        plot.setAbsolute();
        plot.setPivot(Pivot.UpperLeft);
        plot.style.left.set(11, Unit.Percent);
        plot.style.top.set(y + 26, Unit.Pixel);
        plot.style.width.set(86, Unit.Percent);
        plot.style.height.set(41, Unit.Pixel);
        plot.setBackgroundColor(0x282828FF);
        body.addChild(plot);
        for (var observation : chart.bars()) {
            var bar = new OZUIElement();
            bar.setPivot(Pivot.LowerLeft);
            float left = Math.min(98.8f, observation.position() * 100);
            bar.setPosition(left, 100, true);
            float height = chart.upperBound() == 0 ? 0 : (float) (observation.value() / chart.upperBound() * 100);
            bar.setSize(1.2f, Math.max(4, height), true);
            bar.setBackgroundColor(observation.value() == 0 ? 0x929292FF : 0x70C5A3FF);
            bar.setTextTooltip(TIME.format(observation.time()) + "  " + number(observation.value()));
            plot.addChild(bar);
        }
    }

    private OZUIElement button(UIElement parent, String text, float x, float y, float width, Runnable action) {
        var result = tab(text, x, y, width, () -> {
            if (authorized()) action.run();
        });
        parent.addChild(result);
        return result;
    }

    private void line(UIElement parent, String text, float y) {
        lineAt(parent, text, 12, y);
    }

    private void lineAt(UIElement parent, String text, float x, float y) {
        var label = new UILabel(text);
        label.setRichTextEnabled(false);
        label.setPivot(Pivot.UpperLeft);
        label.setPosition(x, y, false);
        label.setFontSize(15);
        label.setTextAlign(TextAnchor.UpperLeft);
        parent.addChild(label);
    }

    private boolean authorized() {
        if (closed) return false;
        if (uiPlayer.isAdmin()) return true;
        close();
        return false;
    }

    @Override
    protected void close() {
        if (closed) return;
        closed = true;
        if (body != null) body.removeAllChilds();
        removeAllChilds();
        super.close();
    }

    void detach() {
        if (closed) return;
        closed = true;
        if (body != null) body.removeAllChilds();
        removeAllChilds();
        uiPlayer.removeUIElement(this);
    }

    private String tr(String key) { return i18n.get("tc.admin." + key, uiPlayer); }
    private String availability(boolean value) { return tr(value ? "available" : "unavailable"); }
    private String number(Number value) { return value == null ? tr("unavailable") : numberFormat.format(value); }
    private static String key(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }
}
