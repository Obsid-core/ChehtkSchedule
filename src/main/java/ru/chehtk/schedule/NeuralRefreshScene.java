package ru.chehtk.schedule;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Random;

import static ru.chehtk.schedule.LiquidMotion.clamp;
import static ru.chehtk.schedule.LiquidMotion.lerp;
import static ru.chehtk.schedule.LiquidMotion.smooth;

@SuppressLint("ViewConstructor") // The scene receives the active UI palette from its host.
final class NeuralRefreshScene extends View {
    private static final float TWO_PI = (float) (2 * Math.PI);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArrayList<Connection> connections = new ArrayList<>();
    private final ScheduleUi ui;
    private final LiquidMotion.Theme theme;
    private final float density;
    private final int lineColor, highlight, glassColor;
    private final Shader halo, core, warningCore, rim;
    private Shader glass, ambient;
    private Node[] nodes = {};
    private int[] degree = {};
    private float radius, centerX, centerY;
    private float lastConnectionUpdate;
    private float sceneTime, presence, spawn, collapse, pulse, quiet;
    private boolean frozen;
    private float frozenAt;

    NeuralRefreshScene(ScheduleUi ui, LiquidMotion.Theme theme) {
        super(ui.context);
        this.ui = ui;
        density = getResources().getDisplayMetrics().density;
        this.theme = theme;
        SchedulePalette.Colors cool = theme.coolPalette.colors(ui.dark);
        glassColor = SchedulePalette.mix(ui.glassSurface, cool.glassSurface, .30f);
        lineColor = SchedulePalette.mix(cool.accent, ui.accent, .24f);
        highlight = SchedulePalette.mix(ui.dark ? ui.ink : ui.surface, cool.ink, ui.dark ? .05f : .03f);
        halo = new RadialGradient(0f, 0f, 1f,
                new int[]{tint(lineColor, .68f), tint(cool.accent, .25f), tint(lineColor, 0f)},
                new float[]{0f, .43f, 1f}, Shader.TileMode.CLAMP);
        core = orbGradient(lineColor);
        warningCore = orbGradient(SchedulePalette.mix(Bento.CREDIT, ui.warning, .32f));
        rim = new LinearGradient(-.7f, -1f, .6f, 1f,
                new int[]{tint(highlight, .91f), tint(lineColor, .40f), tint(highlight, .62f)},
                null, Shader.TileMode.CLAMP);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private Shader orbGradient(int color) {
        return new RadialGradient(-.29f, -.34f, 1.50f,
                new int[]{tint(highlight, .95f), tint(SchedulePalette.mix(highlight, color, .37f), .79f),
                        tint(color, .54f), tint(color, .23f)},
                new float[]{0f, .29f, .67f, 1f}, Shader.TileMode.CLAMP);
    }

    void reset() {
        frozen = false;
        lastConnectionUpdate = 0f;
        for (Connection connection : connections) connection.alpha = connection.target = 0f;
        for (Node node : nodes) node.absorption = 1f;
    }

    void freeze() {
        if (frozen) return;
        frozen = true;
        frozenAt = sceneTime;
        for (Node node : nodes) {
            node.startX = node.x;
            node.startY = node.y;
        }
    }

    void setFrame(float time, float presence, float spawn, float collapse, float pulse, float quiet) {
        sceneTime = time;
        this.presence = presence;
        this.spawn = spawn;
        this.collapse = collapse;
        this.pulse = pulse;
        this.quiet = quiet;
        if (spawn > 0) {
            updateNodes();
            if (!frozen) updateConnections();
        }
        invalidate();
    }

    void setCenterY(float y) {
        if (centerY == y) return;
        centerY = y;
        if (nodes.length > 0) {
            Node anchor = nodes[nodes.length - 1];
            anchor.y = y;
            createAmbient(getWidth(), getHeight());
        }
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        centerX = width * .5f;
        if (centerY == 0f) centerY = height * .44f;
        createNetwork(width, height);
    }

    private void createNetwork(int width, int height) {
        if (width <= 0 || height <= 0) return;
        glass = new LinearGradient(0, 0, width * .74f, height,
                new int[]{SchedulePalette.mix(glassColor, highlight, ui.dark ? .08f : .29f),
                        glassColor, SchedulePalette.mix(glassColor, theme.coolPalette.surface, .48f)},
                new float[]{0f, .50f, 1f}, Shader.TileMode.CLAMP);
        createAmbient(width, height);

        float area = width / (float) ui.dp(100) * height / ui.dp(100);
        int count = Math.max(LiquidMotion.MIN_PARTICLES, Math.min(LiquidMotion.MAX_PARTICLES, Math.round(
                LiquidMotion.PARTICLE_COUNT * (float) Math.sqrt(area / 29f))));
        radius = ui.dp(LiquidMotion.CONNECTION_RADIUS_DP
                * Math.max(.80f, Math.min(1.24f, (float) Math.sqrt(area / 29f))));
        int columns = Math.max(2, (int) Math.round(Math.sqrt(count * (double) width / height)));
        int rows = (count + columns - 1) / columns;
        nodes = new Node[count + 1];
        degree = new int[nodes.length];
        Random random = new Random(5131);
        for (int i = 0; i < count; i++) {
            int row = i / columns;
            int rowCount = Math.min(columns, count - row * columns);
            float x = ((i % columns + .18f + random.nextFloat() * .64f) / rowCount) * width;
            float y = ((row + .18f + random.nextFloat() * .64f) / rows) * height;
            nodes[i] = new Node(x, y, random.nextFloat(), random.nextFloat(), random.nextFloat());
        }
        nodes[count] = new Node(centerX, centerY, 0, 0, 0);
        connections.clear();
        float reach = radius + ui.dp(42);
        for (int i = 0; i < nodes.length; i++) {
            for (int j = i + 1; j < nodes.length; j++) {
                float dx = nodes[i].baseX - nodes[j].baseX;
                float dy = nodes[i].baseY - nodes[j].baseY;
                float distance = dx * dx + dy * dy;
                if (distance < reach * reach) connections.add(new Connection(i, j, distance));
            }
        }
        connections.sort(Comparator.comparingDouble(connection -> connection.baseDistance));
        reset();
        if (spawn > 0f) {
            updateNodes();
            updateConnections();
        }
        if (collapse > 0f || quiet > 0f) freeze();
    }

    private void createAmbient(int width, int height) {
        if (width <= 0 || height <= 0) return;
        ambient = new RadialGradient(centerX, centerY, Math.max(width, height) * .63f,
                new int[]{tint(lineColor, theme.lightOpacity), tint(highlight, theme.lightOpacity * .59f),
                        tint(highlight, 0f)},
                new float[]{0f, .58f, 1f}, Shader.TileMode.CLAMP);
    }

    private void updateNodes() {
        float motion = sceneTime * .001f * LiquidMotion.PARTICLE_SPEED;
        for (int i = 0; i < nodes.length - 1; i++) {
            Node node = nodes[i];
            if (collapse > 0f) {
                float arrival = clamp((collapse - node.phase * .10f) / .90f);
                float towardCenter = arrival * arrival;
                float arc = (float) Math.sin(Math.PI * towardCenter) * (node.drift - .5f) * .26f;
                node.x = lerp(node.startX, centerX, towardCenter) + (centerY - node.startY) * arc;
                node.y = lerp(node.startY, centerY, towardCenter) - (centerX - node.startX) * arc;
                node.absorption = 1f - smooth((arrival - .82f) / .18f);
            } else if (!frozen) {
                node.x = node.baseX + 13f * density * (float) Math.sin(motion * (.29f + node.drift * .12f)
                        + node.phase * TWO_PI);
                node.y = node.baseY + 15f * density * (float) Math.sin(motion * (.36f + node.phase * .15f)
                        + node.drift * TWO_PI);
                node.absorption = 1f;
            }
        }
    }

    private void updateConnections() {
        if (lastConnectionUpdate == 0f || sceneTime - lastConnectionUpdate >= LiquidMotion.CONNECTION_UPDATE_MS) {
            float interval = lastConnectionUpdate == 0f ? LiquidMotion.CONNECTION_UPDATE_MS
                    : sceneTime - lastConnectionUpdate;
            java.util.Arrays.fill(degree, 0);
            for (Connection edge : connections) {
                edge.alpha = edge.opacity(sceneTime);
                edge.since = sceneTime;
                edge.duration = Math.max(1f, interval);
                edge.target = 0f;
                // Occupied slots include outgoing lines until they finish fading.
                if (edge.alpha > .008f) {
                    degree[edge.first]++;
                    degree[edge.second]++;
                }
            }
            float blend = clamp(interval / LiquidMotion.CONNECTION_FADE_MS);
            for (Connection edge : connections) {
                boolean occupied = edge.alpha > .008f;
                if (!occupied && (degree[edge.first] >= LiquidMotion.MAX_CONNECTIONS_PER_NODE
                        || degree[edge.second] >= LiquidMotion.MAX_CONNECTIONS_PER_NODE)) continue;
                float distance = distance(nodes[edge.first], nodes[edge.second]);
                float reach = edge.second == nodes.length - 1 ? radius * 1.18f : radius;
                float strength = 1f - smooth((distance / reach - .26f) / .74f);
                edge.target = lerp(edge.alpha, strength, blend);
                if (!occupied && edge.target > .008f) {
                    degree[edge.first]++;
                    degree[edge.second]++;
                }
            }
            lastConnectionUpdate = sceneTime;
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        if (glass == null || presence <= 0f) return;
        float glassOpacity = LiquidMotion.GLASS_OPACITY * theme.glassStrength;
        shade(glass, glassOpacity * presence);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        shade(ambient, presence);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        paint.setShader(null);
        if (spawn > 0f && collapse < 1f) drawNetwork(canvas);
        drawOrb(canvas);
        paint.setShader(null);
    }

    private void drawNetwork(Canvas canvas) {
        float intensity = presence * LiquidMotion.PARTICLE_OPACITY * (1f - .80f * quiet);
        paint.setStrokeWidth(Math.max(.75f, density * LiquidMotion.LINE_WIDTH_DP));
        for (int i = 0; i < connections.size(); i++) {
            Connection edge = connections.get(i);
            Node from = nodes[edge.first];
            Node to = nodes[edge.second];
            float visibility = Math.min(appearance(from), appearance(to));
            float alpha = intensity * visibility * edge.opacity(frozen ? frozenAt : sceneTime)
                    * (1f - smooth(collapse));
            if (alpha < .009f) continue;
            paint.setColor(tint(lineColor, alpha * (ui.dark ? LiquidMotion.DARK_LINE_OPACITY : LiquidMotion.LIGHT_LINE_OPACITY)));
            canvas.drawLine(from.x, from.y, to.x, to.y, paint);
            if (i % 5 == 0 && !frozen) {
                float position = ((sceneTime + i * 937f) % 5300f) / 1700f;
                if (position < 1f) {
                    paint.setColor(tint(lineColor, alpha * smooth(position * 4f)
                            * smooth((1f - position) * 4f)));
                    canvas.drawCircle(lerp(from.x, to.x, position), lerp(from.y, to.y, position),
                            density * 1.6f, paint);
                }
            }
        }
        for (int i = 0; i < nodes.length - 1; i++) {
            Node node = nodes[i];
            paint.setColor(tint(lineColor, appearance(node) * intensity));
            canvas.drawCircle(node.x, node.y,
                    density * lerp(LiquidMotion.MIN_PARTICLE_DP, LiquidMotion.MAX_PARTICLE_DP, node.drift) * .50f, paint);
        }
    }

    private float appearance(Node node) {
        return smooth((spawn - node.phase * .50f) * 2f) * node.absorption;
    }

    private void drawOrb(Canvas canvas) {
        float breath = (float) Math.cos(TWO_PI * sceneTime / LiquidMotion.ORB_PULSE_MS);
        float energy = smooth(collapse) * .20f + pulse * .42f;
        float breathingScale = lerp(LiquidMotion.ORB_MIN_SCALE, LiquidMotion.ORB_MAX_SCALE, (1f - breath) / 2f);
        float scale = lerp(breathingScale, 1f, quiet) * lerp(.69f, 1f, presence)
                * (1f + energy * .29f);
        int save = canvas.save();
        canvas.translate(centerX, centerY);
        float size = density * LiquidMotion.ORB_SIZE_DP * .5f * scale;
        canvas.scale(size, size);
        canvas.save();
        canvas.scale(2.55f, 2.55f);
        shade(halo, presence * LiquidMotion.GLOW_INTENSITY * theme.glowStrength * (1f + energy));
        canvas.drawCircle(0, 0, 1, paint);
        canvas.restore();
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(.015f);
        float wave = (sceneTime % LiquidMotion.ORB_PULSE_MS) / LiquidMotion.ORB_PULSE_MS;
        paint.setColor(tint(lineColor, presence * (1f - quiet) * .19f
                * (float) Math.sin(Math.PI * wave)));
        canvas.drawCircle(0, 0, 1.06f + .46f * wave, paint);
        paint.setColor(tint(highlight, presence * pulse * .22f));
        canvas.drawCircle(0, 0, 1.09f + (1f - pulse) * .72f, paint);
        paint.setStyle(Paint.Style.FILL);
        shade(core, presence);
        canvas.drawCircle(0, 0, 1, paint);
        shade(warningCore, presence * quiet);
        canvas.drawCircle(0, 0, 1, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(.025f);
        shade(rim, presence * (.82f + energy * .18f));
        canvas.drawCircle(0, 0, .985f, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restoreToCount(save);
    }

    private void shade(Shader shader, float alpha) {
        paint.setShader(shader);
        paint.setAlpha(Math.round(255f * clamp(alpha)));
    }

    private static float distance(Node first, Node second) {
        float dx = first.x - second.x;
        float dy = first.y - second.y;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static int tint(int color, float alpha) {
        return color & 0x00ffffff | Math.round(Color.alpha(color) * clamp(alpha)) << 24;
    }

    private static final class Node {
        final float baseX, baseY, phase, drift;
        float x, y, startX, startY, absorption = 1f;

        Node(float x, float y, float phase, float drift, float offset) {
            this.baseX = this.x = x;
            this.baseY = this.y = y;
            this.phase = phase;
            this.drift = (drift + offset) * .5f;
        }
    }

    private static final class Connection {
        final int first, second;
        final float baseDistance;
        float alpha, target, since, duration = 1f;

        Connection(int first, int second, float baseDistance) {
            this.first = first;
            this.second = second;
            this.baseDistance = baseDistance;
        }

        float opacity(float time) {
            return lerp(alpha, target, clamp((time - since) / duration));
        }
    }
}
