package net.jackcooper.shape_shifters_combat.client;

import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntIterator;
import net.jackcooper.shape_shifters_combat.game.Bond;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.render.*;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Divider;
import net.minecraft.util.math.MathHelper;

import java.util.*;

final class Vanilla {
    static final Identifier WINDOW = Identifier.of("minecraft", "textures/gui/demo_background.png");
    private static final Identifier WOOD = Identifier.of("minecraft", "textures/block/spruce_planks.png");
    private static final Identifier BUTTON = Identifier.ofVanilla("widget/button");
    private static final Identifier BUTTON_HIGHLIGHTED = Identifier.ofVanilla("widget/button_highlighted");
    private static final Identifier BUTTON_DISABLED = Identifier.ofVanilla("widget/button_disabled");
    private static final Identifier HEART_CONTAINER = Identifier.ofVanilla("hud/heart/container");
    private static final Identifier HEART_FULL = Identifier.ofVanilla("hud/heart/full");
    private static final Identifier XP_BACKGROUND = Identifier.of("minecraft", "textures/gui/sprites/hud/experience_bar_background.png");
    private static final Identifier XP_PROGRESS = Identifier.of("minecraft", "textures/gui/sprites/hud/experience_bar_progress.png");
    private static final Map<Item, ItemStack> ITEMS = new IdentityHashMap<>();
    private static final Map<Frame, Slice[]> FRAMES = new HashMap<>();

    private record Frame(Identifier texture, int width, int height, int edge, int sourceWidth, int sourceHeight, int v) {}
    private record Slice(int x0, int y0, int x1, int y1, float u0, float v0, float u1, float v1) {}

    // Let vanilla divide and crop each fixed table layout once. Keep only its rectangles.
    private static final class SliceCollector extends DrawContext {
        private final List<Slice> slices = new ArrayList<>();

        SliceCollector(DrawContext context, Frame f) {
            super(MinecraftClient.getInstance(), context.getVertexConsumers());
            nineSlice(f.texture, 0, 0, f.width, f.height, f.edge, f.sourceWidth, f.sourceHeight, 0, f.v);
        }

        // 1.21 removed DrawContext.drawNineSlicedTexture; record the same nine-sliced rectangles here.
        private void nineSlice(Identifier texture, int x, int y, int width, int height, int outer,
                               int centerWidth, int centerHeight, int u, int v) {
            int left = Math.min(outer, width / 2), right = left;
            int top = Math.min(outer, height / 2), bottom = top;
            if (width == centerWidth && height == centerHeight) {
                drawTexture(texture, x, y, u, v, width, height);
            } else if (height == centerHeight) {
                drawTexture(texture, x, y, u, v, left, height);
                repeat(texture, x + left, y, width - right - left, height,
                        u + left, v, centerWidth - right - left, centerHeight);
                drawTexture(texture, x + width - right, y, u + centerWidth - right, v, right, height);
            } else if (width == centerWidth) {
                drawTexture(texture, x, y, u, v, width, top);
                repeat(texture, x, y + top, width, height - bottom - top,
                        u, v + top, centerWidth, centerHeight - bottom - top);
                drawTexture(texture, x, y + height - bottom, u, v + centerHeight - bottom, width, bottom);
            } else {
                drawTexture(texture, x, y, u, v, left, top);
                repeat(texture, x + left, y, width - right - left, top,
                        u + left, v, centerWidth - right - left, top);
                drawTexture(texture, x + width - right, y, u + centerWidth - right, v, right, top);
                drawTexture(texture, x, y + height - bottom, u, v + centerHeight - bottom, left, bottom);
                repeat(texture, x + left, y + height - bottom, width - right - left, bottom,
                        u + left, v + centerHeight - bottom, centerWidth - right - left, bottom);
                drawTexture(texture, x + width - right, y + height - bottom,
                        u + centerWidth - right, v + centerHeight - bottom, right, bottom);
                repeat(texture, x, y + top, left, height - bottom - top,
                        u, v + top, left, centerHeight - bottom - top);
                repeat(texture, x + left, y + top, width - right - left, height - bottom - top,
                        u + left, v + top, centerWidth - right - left, centerHeight - bottom - top);
                repeat(texture, x + width - right, y + top, right, height - bottom - top,
                        u + centerWidth - right, v + top, right, centerHeight - bottom - top);
            }
        }

        private void repeat(Identifier texture, int x, int y, int width, int height, int u, int v,
                            int textureWidth, int textureHeight) {
            int px = x;
            for (IntIterator xs = divider(width, textureWidth); xs.hasNext(); ) {
                int w = xs.nextInt();
                int u0 = u + (textureWidth - w) / 2;
                int py = y;
                for (IntIterator ys = divider(height, textureHeight); ys.hasNext(); ) {
                    int h = ys.nextInt();
                    int v0 = v + (textureHeight - h) / 2;
                    drawTexture(texture, px, py, u0, v0, w, h);
                    py += h;
                }
                px += w;
            }
        }

        private static IntIterator divider(int sideLength, int textureSideLength) {
            return new Divider(sideLength, MathHelper.ceilDiv(sideLength, textureSideLength));
        }

        @Override public void drawTexture(Identifier texture, int x, int y, int u, int v, int width, int height) {
            drawTexture(texture, x, y, (float) u, (float) v, width, height, 256, 256);
        }

        // Forge routes the tiled edges and centre here, while corners use the integer overload.
        @Override public void drawTexture(Identifier texture, int x, int y, float u, float v, int width, int height,
                                          int textureWidth, int textureHeight) {
            slices.add(new Slice(x, y, x + width, y + height, u / textureWidth, v / textureHeight,
                    (u + width) / textureWidth, (v + height) / textureHeight));
        }
    }

    private static void drawFrame(DrawContext context, Frame frame) {
        Slice[] slices = FRAMES.get(frame);
        if (slices == null) {
            slices = new SliceCollector(context, frame).slices.toArray(Slice[]::new);
            FRAMES.put(frame, slices);
        }
        RenderSystem.setShaderTexture(0, frame.texture);
        RenderSystem.setShader(GameRenderer::getPositionTexProgram);
        var matrix = context.getMatrices().peek().getPositionMatrix();
        var buffer = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE);
        for (Slice s : slices) {
            buffer.vertex(matrix, s.x0, s.y0, 0).texture(s.u0, s.v0);
            buffer.vertex(matrix, s.x0, s.y1, 0).texture(s.u0, s.v1);
            buffer.vertex(matrix, s.x1, s.y1, 0).texture(s.u1, s.v1);
            buffer.vertex(matrix, s.x1, s.y0, 0).texture(s.u1, s.v0);
        }
        BufferRenderer.drawWithGlobalProgram(buffer.end());
    }

    static void frame(DrawContext c, int x, int y, int w, int h) {
        c.fill(x + 4, y + 5, x + w + 4, y + h + 5, 0x47000000);
        var m = c.getMatrices();
        m.push();
        m.translate(x, y, 0);
        m.scale(2, 2, 1);
        drawFrame(c, new Frame(WINDOW, w / 2, h / 2, 4, 248, 166, 0));
        m.pop();
    }

    static void button(DrawContext c, int x, int y, int w, int h, boolean hot, boolean active) {
        var m = c.getMatrices();
        m.push();
        m.translate(x, y, 0);
        m.scale(w / (float) (w / 2), h / (float) (h / 2), 1);
        c.drawGuiTexture(!active ? BUTTON_DISABLED : hot ? BUTTON_HIGHLIGHTED : BUTTON, 0, 0, w / 2, h / 2);
        m.pop();
        if (hot) c.drawBorder(x, y, w, h, 0xffffffff);
    }

    static void slot(DrawContext c, int x, int y, int w, int h, int fill) {
        c.fill(x, y, x + w, y + h, 0xfffefefe);
        c.fill(x, y, x + w - 2, y + h - 2, 0xff393939);
        c.fill(x + 2, y + 2, x + w - 2, y + h - 2, fill | 0xff000000);
    }

    static void groove(DrawContext c, int x, int y, int w) {
        c.fill(x, y, x + w, y + 2, 0xff777777);
        c.fill(x, y + 2, x + w, y + 4, 0xffffffff);
    }

    static void sign(DrawContext c, int x, int y, int w, int h) {
        slot(c, x, y, w, h, 0x362514);
        for (int px = 4; px < w - 4; px += 64) {
            int width = Math.min(64, w - 4 - px);
            c.drawTexture(WOOD, x + px, y + 4, width, h - 8, 0, 0, Math.max(1, width / 4), 16, 16, 16);
        }
        c.fill(x + 4, y + 4, x + w - 4, y + h - 4, 0x480d0703);
    }

    static void item(DrawContext c, Item item, int x, int y, int size) {
        var m = c.getMatrices();
        m.push();
        m.translate(x, y, 1);
        m.scale(size / 16f, size / 16f, .4f);
        c.drawItem(ITEMS.computeIfAbsent(item, ItemStack::new), 0, 0);
        m.pop();
    }

    static void avatar(DrawContext c, String name, int x, int y, int size) {
        var network = MinecraftClient.getInstance().getNetworkHandler();
        var entry = network == null ? null : network.getPlayerListEntry(name);
        if (entry == null) item(c, Items.PLAYER_HEAD, x, y, size);
        else PlayerSkinDrawer.draw(c, entry.getSkinTextures(), x, y, size);
    }

    static void heart(DrawContext c, int x, int y, int size) {
        c.drawGuiTexture(HEART_CONTAINER, x, y, size, size);
        c.drawGuiTexture(HEART_FULL, x, y, size, size);
    }

    static void experience(DrawContext c, int x, int y, int width, float fraction) {
        c.drawTexture(XP_BACKGROUND, x, y, width, 10, 0, 0, 182, 5, 182, 5);
        int fill = (int) (width * fraction);
        if (fill > 0) c.drawTexture(XP_PROGRESS, x, y, fill, 10, 0, 0, Math.max(1, (int) (182 * fraction)), 5, 182, 5);
    }

    static Item icon(Bond bond) {
        return Registries.ITEM.getOrEmpty(bond.icon).orElse(Items.BOOK);
    }

    private Vanilla() {}
}
