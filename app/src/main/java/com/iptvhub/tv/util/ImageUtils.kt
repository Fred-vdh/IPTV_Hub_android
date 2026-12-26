package com.iptvhub.tv.util

object ImageUtils {
    private val PI_CNAME_REGEX = Regex("""https?://[^/]*pi-cname\.com(?::\d+)?/images/""", RegexOption.IGNORE_CASE)

    /**
     * Normalise les URLs d'images provenant des serveurs Xtream / TMDB :
     * - Répare les URLs mortes pi-cname.com:8080 vers le miroir actif i.pure-redirect.com
     * - Préfixe les chemins relatifs TMDB (/...) par l'URL de base TMDB
     * - Complète les schémas relatifs // en https://
     */
    fun normalizeImageUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        var clean = url.trim()
        if (clean.startsWith("//")) {
            clean = "https:$clean"
        } else if (clean.startsWith("/")) {
            clean = "https://image.tmdb.org/t/p/w500$clean"
        }
        if (clean.contains("pi-cname.com", ignoreCase = true) && clean.contains("/images/")) {
            clean = clean.replace(PI_CNAME_REGEX, "http://i.pure-redirect.com/images/")
        }
        return clean.takeIf { it.isNotBlank() }
    }

    /**
     * Charge une affiche (format vertical 2:3) de manière ultra-optimisée pour Android TV :
     * - Normalise l'URL (chemins TMDB, fix redirections)
     * - Sous-échantillonnage 300x450 px (décodage CPU instantané)
     * - Format RGB_565 (gain de 50% de RAM sans perte visuelle)
     * - Cache disque RESOURCE (stocke la miniature ~35 Ko au lieu du fichier brut 2 Mo)
     */
    fun loadPoster(
        imageView: android.widget.ImageView,
        url: String?,
        placeholderRes: Int = com.iptvhub.tv.R.drawable.ic_ref_movie,
        width: Int = 300,
        height: Int = 450,
        crossFade: Boolean = true
    ) {
        val cleanUrl = normalizeImageUrl(url)
        if (cleanUrl.isNullOrBlank()) {
            imageView.setImageResource(placeholderRes)
            return
        }
        var req = com.bumptech.glide.Glide.with(imageView.context)
            .load(cleanUrl)
            .override(width, height)
            .centerCrop()
            .format(com.bumptech.glide.load.DecodeFormat.PREFER_RGB_565)
            .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE)
            .placeholder(placeholderRes)
            .error(placeholderRes)

        if (crossFade) {
            req = req.transition(com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions.withCrossFade(150))
        }
        req.into(imageView)
    }

    /**
     * Charge une vignette de programme ou d'épisode (format 16:9).
     */
    fun loadThumbnail(
        imageView: android.widget.ImageView,
        url: String?,
        placeholderRes: Int = com.iptvhub.tv.R.drawable.bg_hero_poster_placeholder,
        width: Int = 480,
        height: Int = 270,
        crossFade: Boolean = true
    ) {
        val cleanUrl = normalizeImageUrl(url)
        if (cleanUrl.isNullOrBlank()) {
            imageView.setImageResource(placeholderRes)
            return
        }
        var req = com.bumptech.glide.Glide.with(imageView.context)
            .load(cleanUrl)
            .override(width, height)
            .centerCrop()
            .format(com.bumptech.glide.load.DecodeFormat.PREFER_RGB_565)
            .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE)
            .placeholder(placeholderRes)
            .error(placeholderRes)

        if (crossFade) {
            req = req.transition(com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions.withCrossFade(150))
        }
        req.into(imageView)
    }

    /**
     * Charge un logo de chaîne TV avec support de la transparence (ARGB_8888).
     * Évite tout placeholder sous-jacent ou crossFade qui crée une surimpression fantôme sous les logos transparents.
     */
    fun loadChannelLogo(
        imageView: android.widget.ImageView,
        url: String?,
        placeholderRes: Int = com.iptvhub.tv.R.drawable.ic_ref_live_tv,
        size: Int = 180,
        crossFade: Boolean = false
    ) {
        val cleanUrl = normalizeImageUrl(url)
        if (cleanUrl.isNullOrBlank()) {
            imageView.setImageResource(placeholderRes)
            return
        }

        // Nettoyer l'image précédente pour empêcher toute superposition sous les PNG transparents
        com.bumptech.glide.Glide.with(imageView.context).clear(imageView)
        imageView.setImageDrawable(null)

        var req = com.bumptech.glide.Glide.with(imageView.context)
            .load(cleanUrl)
            .override(size, size)
            .fitCenter()
            .dontAnimate()
            .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE)
            .error(placeholderRes)
            .fallback(placeholderRes)

        if (crossFade) {
            req = req.transition(com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions.withCrossFade(150))
        }
        req.into(imageView)
    }

    /**
     * Charge un fond de scène cinématique panoramique (Backdrop 16:9).
     */
    fun loadBackdrop(
        imageView: android.widget.ImageView,
        url: String?,
        width: Int = 1280,
        height: Int = 720,
        crossFade: Boolean = true
    ) {
        val cleanUrl = normalizeImageUrl(url)
        if (cleanUrl.isNullOrBlank()) return

        var req = com.bumptech.glide.Glide.with(imageView.context)
            .load(cleanUrl)
            .override(width, height)
            .centerCrop()
            .format(com.bumptech.glide.load.DecodeFormat.PREFER_RGB_565)
            .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.RESOURCE)

        if (crossFade) {
            req = req.transition(com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions.withCrossFade(300))
        }
        req.into(imageView)
    }
}

