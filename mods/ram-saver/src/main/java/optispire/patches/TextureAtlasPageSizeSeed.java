package optispire.patches;

import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.TextureAtlas;
import com.badlogic.gdx.utils.Array;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.evacipated.cardcrawl.modthespire.lib.SpirePrefixPatch;
import optispire.RamSaver;

/**
 * Seeds lazy Texture page dimensions declared in TextureAtlas headers for obfuscated or
 * non-direct-header lazy formats (such as VUPShionMod's .sff Spine atlases) so AtlasRegion
 * construction does not need to open, decrypt, or decode atlas page streams just to read sizes.
 */
@SpirePatch2(
        clz = TextureAtlas.class,
        method = "load",
        paramtypez = { TextureAtlas.TextureAtlasData.class }
)
public class TextureAtlasPageSizeSeed {
    @SpirePrefixPatch
    public static void seedDeclaredSizes(Object[] __args) {
        if (__args == null || __args.length == 0 || !(__args[0] instanceof TextureAtlas.TextureAtlasData)) {
            return;
        }
        seed((TextureAtlas.TextureAtlasData) __args[0]);
    }

    public static void seed(TextureAtlas.TextureAtlasData data) {
        if (data == null) {
            return;
        }
        Array<TextureAtlas.TextureAtlasData.Page> pages = data.getPages();
        if (pages == null) {
            return;
        }
        for (int i = 0; i < pages.size; i++) {
            TextureAtlas.TextureAtlasData.Page page = pages.get(i);
            if (page == null || page.texture != null || page.textureFile == null) {
                continue;
            }
            if (!Texture.isAtlasDeclaredSizeSeedable(page.textureFile)) {
                continue;
            }
            int width = (int) page.width;
            int height = (int) page.height;
            if (width <= 0 || height <= 0 || width != page.width || height != page.height) {
                continue;
            }
            if (!page.textureFile.exists()) {
                continue;
            }
            Texture.TextureFilter minFilter = page.minFilter == null ? Texture.TextureFilter.Nearest : page.minFilter;
            Texture.TextureFilter magFilter = page.magFilter == null ? Texture.TextureFilter.Nearest : page.magFilter;
            Texture.TextureWrap uWrap = page.uWrap == null ? Texture.TextureWrap.ClampToEdge : page.uWrap;
            Texture.TextureWrap vWrap = page.vWrap == null ? Texture.TextureWrap.ClampToEdge : page.vWrap;
            String key = RamSaver.textureKey(
                    page.textureFile,
                    page.format,
                    page.useMipMaps,
                    minFilter,
                    magFilter,
                    uWrap,
                    vWrap
            );
            if (RamSaver.getCachedTextureSize(key) == null) {
                RamSaver.cacheTextureSize(key, width, height);
            }
        }
    }
}
