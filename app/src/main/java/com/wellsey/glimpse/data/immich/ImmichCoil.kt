package com.wellsey.glimpse.data.immich

import coil.map.Mapper
import coil.request.Options
import com.wellsey.glimpse.data.MediaThumb
import okhttp3.Interceptor
import okhttp3.Response

/** Adds the Immich sign-in to requests going to the connected server (and only there). */
object ImmichAuthInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val account = Immich.account.value
        if (account == null || !Immich.isServerUrl(req.url.toString())) return chain.proceed(req)
        val (k, v) = Immich.authHeader(account)
        return chain.proceed(req.newBuilder().header(k, v).build())
    }
}

/** Grid thumbnails of server items come from Immich's own thumbnail endpoint. */
class ImmichThumbMapper : Mapper<MediaThumb, String> {
    override fun map(data: MediaThumb, options: Options): String? {
        val scheme = data.uri.scheme
        if (scheme != "http" && scheme != "https") return null
        val id = Immich.assetIdOf(data.uri) ?: return null
        return runCatching { Immich.thumbnailUrl(id, big = data.size > 400) }.getOrNull()
    }
}
