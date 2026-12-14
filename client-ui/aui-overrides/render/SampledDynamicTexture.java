package com.sighs.apricityui.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import java.nio.file.Path;

/** AUI owns the image and texture. ExternalTextureProvider borrows the handle across reloads. */
public final class SampledDynamicTexture implements TextureHandle, AutoCloseable {
    private final NativeImage image;
    private final TextureResources resources;
    private GpuSampler sampler;
    private boolean closed;

    public SampledDynamicTexture(String name, NativeImage image, boolean linear) {
        this.image = image;
        setLinear(linear);
        resources = TextureResources.from2dImage(() -> name, image, sampler);
    }

    public SampledDynamicTexture(String name, int width, int height, boolean linear) {
        this(name, new NativeImage(width, height, true), linear);
    }

    public void setLinear(boolean linear) {
        sampler = RenderSystem.getSamplerCache().getClampToEdge(linear ? FilterMode.LINEAR : FilterMode.NEAREST);
    }

    public GpuTexture getTexture() { return closed ? null : resources.texture(); }
    @Override public GpuTextureView textureView() { return closed ? null : resources.textureView(); }
    @Override public GpuSampler sampler() { return sampler; }
    public void dumpContents(Identifier id, Path dir) { if (!closed) resources.dumpContents(id, dir); }

    @Override public void close() {
        if (!closed) {
            closed = true;
            resources.close();
            image.close();
        }
    }
}
