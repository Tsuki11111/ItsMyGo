package com.tsuk1.itsmygo.common.constants;

import java.util.Map;
import java.util.Set;

/** 文件存储常量：允许的扩展名、Content-Type、对象前缀与各场景大小上限。 */
public final class StorageConstants {

    public static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "gif", "webp");
    public static final Map<String, String> CONTENT_TYPES = Map.of(
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "png", "image/png",
            "gif", "image/gif",
            "webp", "image/webp");

    public static final String PRODUCT_PREFIX = "products/";
    public static final String THUMB_PREFIX = "products/thumbs/";
    public static final int THUMB_SIZE = 400;
    public static final float THUMB_QUALITY = 0.82f;

    /** 头像和店铺 Logo 单独限 2MB —— 商品图有 5MB 上限兜着 */
    public static final long PRODUCT_IMAGE_MAX_BYTES = 5L * 1024 * 1024;
    public static final long AVATAR_MAX_BYTES = 2L * 1024 * 1024;
    public static final long MERCHANT_LOGO_MAX_BYTES = 2L * 1024 * 1024;
    public static final long CHAT_IMAGE_MAX_BYTES = 5L * 1024 * 1024;
    public static final long AFTER_SALE_IMAGE_MAX_BYTES = 5L * 1024 * 1024;

    private StorageConstants() {
    }
}
