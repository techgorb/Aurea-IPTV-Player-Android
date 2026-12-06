/* AUREA Custom Web Receiver.
 * Provider credentials are accepted only in the Cast LOAD credentials field.
 * They are kept in memory for the active load and are never logged or persisted.
 */
(function () {
  'use strict';

  var CREDENTIALS_TYPE = 'com.aurea.cast.provider.v1';
  var context = cast.framework.CastReceiverContext.getInstance();
  var playerManager = context.getPlayerManager();

  function parsePayload(loadRequest) {
    if (!loadRequest || loadRequest.credentialsType !== CREDENTIALS_TYPE || typeof loadRequest.credentials !== 'string') {
      throw new Error('This AUREA media request is missing its provider handoff data.');
    }
    if (loadRequest.credentials.length > 16384) throw new Error('The provider handoff is larger than the supported safety limit.');
    var payload;
    try { payload = JSON.parse(loadRequest.credentials); }
    catch (_) { throw new Error('The provider handoff data is invalid.'); }
    if (!payload || typeof payload !== 'object' || Array.isArray(payload)) throw new Error('The provider handoff data is invalid.');
    if (payload.type === 'xtream') {
      if (typeof payload.server !== 'string' || payload.server.length > 2048 ||
          typeof payload.username !== 'string' || payload.username.length > 512 ||
          typeof payload.password !== 'string' || payload.password.length > 512 ||
          typeof payload.streamId !== 'string' || payload.streamId.length > 256) {
        throw new Error('The Xtream provider details exceed the supported limits.');
      }
    } else if (payload.type === 'local-file' || payload.type === 'm3u' || payload.type === 'stalker-resolved') {
      if (typeof payload.mediaUrl !== 'string' || payload.mediaUrl.length > 8192) {
        throw new Error('The provider playback address is missing or too long.');
      }
    } else {
      throw new Error('This AUREA provider type is not supported by this receiver.');
    }
    return payload;
  }

  function safeHttpUrl(raw, allowHttp) {
    var url;
    try { url = new URL(String(raw || '')); }
    catch (_) { throw new Error('The provider returned an invalid playback address.'); }
    if (url.protocol !== 'https:' && !(allowHttp === true && url.protocol === 'http:')) {
      throw new Error('This provider requires an unsupported or unapproved connection type.');
    }
    if (url.username || url.password) {
      // Xtream URLs are assembled below; provider URLs supplied by M3U/Stalker
      // must not smuggle credentials inside the authority component.
      throw new Error('The playback address contains unsupported embedded login details.');
    }
    return url.toString();
  }

  function encodePath(value) { return encodeURIComponent(String(value || '')); }

  function resolveProviderUrl(loadRequest) {
    var p = parsePayload(loadRequest);
    var allowHttp = p.allowInsecureHttp === true;

    if (p.type === 'xtream') {
      // Synchronous fallback for API panels which disable cross-origin API calls.
      // The async LOAD interceptor below normally authenticates, reads server_info
      // and get_vod_info/get_series_info directly on the Cast device first.
      var server = safeHttpUrl(p.server, allowHttp).replace(/\/+$/, '');
      var kind = String(p.kind || '');
      var folder = ({ live: 'live', movie: 'movie', series: 'series' })[kind];
      var ext = String(p.extension || (kind === 'live' ? 'ts' : 'mp4'));
      var streamId = String(p.streamId || '');
      if (!folder || !streamId || /[\\/]/.test(streamId) || !/^[A-Za-z0-9]{1,12}$/.test(ext)) {
        throw new Error('The Xtream stream details are incomplete.');
      }
      if (!p.username || !p.password) throw new Error('The Xtream login details are missing.');
      return server + '/' + folder + '/' + encodePath(p.username) + '/' + encodePath(p.password) + '/' + encodePath(streamId) + '.' + ext;
    }

    if (p.type === 'local-file') {
      return safeHttpUrl(p.mediaUrl, true);
    }

    if (p.type === 'm3u' || p.type === 'stalker-resolved') {
      if (p.type === 'm3u' && Array.isArray(p.unsupportedHeaders) && p.unsupportedHeaders.length) {
        throw new Error('This playlist needs browser-restricted headers (' + p.unsupportedHeaders.join(', ') + '). This Cast receiver cannot safely reproduce them.');
      }
      return safeHttpUrl(p.mediaUrl, allowHttp);
    }
    throw new Error('This AUREA provider type is not supported by this receiver.');
  }

  function requestHeaders(loadRequest) {
    var p;
    try { p = parsePayload(loadRequest); } catch (_) { return {}; }
    if (p.type !== 'm3u' || !p.headers || typeof p.headers !== 'object') return {};
    var allowed = {
      authorization: 'Authorization',
      'x-api-key': 'X-API-Key',
      'x-auth-token': 'X-Auth-Token',
      'x-playback-token': 'X-Playback-Token',
      'x-iptv-token': 'X-IPTV-Token'
    };
    var result = {};
    Object.keys(p.headers).forEach(function (key) {
      var normalized = key.toLowerCase();
      var canonical = allowed[normalized];
      if (!canonical) return;
      var value = String(p.headers[key] || '');
      if (!value || value.length > 2048 || /[\r\n]/.test(value)) return;
      result[canonical] = value;
    });
    return result;
  }

  // The TV authenticates against the provider API and resolves the true media
  // endpoint itself. The sender transfers only the provider base + item identity
  // in Cast credentials; the resulting credential-bearing URL is kept in memory
  // and hidden behind a synthetic media content ID.
  var resolvedMediaUrls = Object.create(null);
  function apiUrl(server, username, password, action, keyName, keyValue) {
    var url = server.replace(/\/+$/, '') + '/player_api.php';
    var params = new URLSearchParams();
    params.set('username', username);
    params.set('password', password);
    if (action) params.set('action', action);
    if (keyName && keyValue) params.set(keyName, keyValue);
    return url + '?' + params.toString();
  }

  function providerDirectUrl(raw, mediaBase, allowHttp) {
    if (typeof raw !== 'string' || !raw.trim()) return '';
    try { return safeHttpUrl(new URL(raw.trim(), mediaBase.replace(/\/?$/, '/') ).toString(), allowHttp); }
    catch (_) { return ''; }
  }

  function inferContentType(url, fallback) {
    try {
      var path = new URL(url).pathname.toLowerCase();
      if (path.endsWith('.m3u8')) return 'application/x-mpegURL';
      if (path.endsWith('.mpd')) return 'application/dash+xml';
      if (path.endsWith('.mp4') || path.endsWith('.m4v')) return 'video/mp4';
      if (path.endsWith('.mkv')) return 'video/x-matroska';
      if (path.endsWith('.webm')) return 'video/webm';
      if (path.endsWith('.ts') || path.endsWith('.m2ts')) return 'video/mp2t';
      if (path.endsWith('.avi')) return 'video/x-msvideo';
      if (path.endsWith('.mov')) return 'video/quicktime';
    } catch (_) {}
    return fallback || 'video/mp4';
  }

  function providerStreamBase(server, info, allowHttp) {
    if (!info || typeof info.url !== 'string' || !info.url.trim()) return server;
    var configured = new URL(server);
    var protocol = String(info.server_protocol || configured.protocol.replace(':', '')).toLowerCase();
    if (protocol !== 'http' && protocol !== 'https') protocol = configured.protocol.replace(':', '');
    var raw = info.url.trim().replace(/\/+$/, '');
    var explicitScheme = /^https?:\/\//i.test(raw);
    var candidate = new URL(/^\/\//.test(raw) ? protocol + ':' + raw : (explicitScheme ? raw : protocol + '://' + raw));
    if (candidate.username || candidate.password || candidate.search || candidate.hash) throw new Error('The provider returned an invalid streaming server address.');
    if (candidate.protocol !== 'https:' && !(allowHttp && candidate.protocol === 'http:')) throw new Error('The provider returned an unapproved streaming protocol.');
    // An explicit URL scheme is authoritative. HTTPS must use https_port; do not
    // silently attach an HTTP port to an HTTPS host when https_port is missing.
    protocol = candidate.protocol.replace(':', '').toLowerCase();
    var portValue = protocol === 'https' ? info.https_port : info.port;
    var port = Number(portValue || 0);
    if (!candidate.port && Number.isInteger(port) && port > 0 && port <= 65535) candidate.port = String(port);
    if (!candidate.port && candidate.hostname.toLowerCase() === configured.hostname.toLowerCase() &&
        candidate.protocol === configured.protocol && configured.port) candidate.port = configured.port;
    // server_info.url can be the API endpoint itself. Remove known endpoint suffixes
    // but preserve custom base-path prefixes used by reverse-proxy deployments.
    candidate.pathname = candidate.pathname.replace(/\/(?:player_api\.php|get\.php|xmltv\.php|panel_api\.php|server\/load\.php|portal\.php|c)$/i, '').replace(/\/+$/, '');
    return candidate.toString().replace(/\/+$/, '');
  }

  async function fetchXtreamJson(url) {
    var response;
    try {
      response = await fetch(url, { method: 'GET', cache: 'no-store', credentials: 'omit', mode: 'cors' });
    } catch (_) {
      throw new Error('The TV could not contact the Xtream API. The provider may block Cast receiver API access (CORS).');
    }
    if (!response.ok) throw new Error('The Xtream API returned HTTP ' + response.status + '.');
    try { return await response.json(); }
    catch (_) { throw new Error('The Xtream API returned an unreadable response.'); }
  }

  async function resolveXtreamOnTv(p) {
    var base = safeHttpUrl(p.server, p.allowInsecureHttp === true).replace(/\/+$/, '');
    var credentials = { user: p.username, pass: p.password };
    var auth = await fetchXtreamJson(apiUrl(base, credentials.user, credentials.pass));
    if (!auth || !auth.user_info || Number(auth.user_info.auth) !== 1) throw new Error('The Xtream provider rejected the TV login.');
    var serverInfo = auth.server_info || (auth.user_info && auth.user_info.server_info);
    var mediaBase = providerStreamBase(base, serverInfo, p.allowInsecureHttp === true);
    var kind = String(p.kind || '');
    var folder = ({ live: 'live', movie: 'movie', series: 'series' })[kind];
    if (!folder) throw new Error('The Xtream media type is not supported.');
    var streamId = String(p.streamId || '');
    var ext = String(p.extension || (kind === 'live' ? 'ts' : 'mp4'));
    var directUrl = '';

    if (kind === 'movie') {
      var vodId = String(p.catalogId || p.streamId || '');
      if (vodId) {
        var vod = await fetchXtreamJson(apiUrl(base, credentials.user, credentials.pass, 'get_vod_info', 'vod_id', vodId));
        var movie = vod && (vod.movie_data || vod.info);
        if (movie) {
          streamId = String(movie.stream_id || streamId);
          ext = String(movie.container_extension || ext);
          directUrl = providerDirectUrl(movie.direct_source, mediaBase, p.allowInsecureHttp === true);
        }
      }
    } else if (kind === 'series') {
      var seriesId = String(p.seriesId || p.catalogId || '');
      var episodeId = String(p.episodeId || p.streamId || '');
      if (seriesId && episodeId) {
        var series = await fetchXtreamJson(apiUrl(base, credentials.user, credentials.pass, 'get_series_info', 'series_id', seriesId));
        var seasons = series && series.episodes;
        if (seasons && typeof seasons === 'object') {
          Object.keys(seasons).some(function (season) {
            var episodes = seasons[season];
            if (!Array.isArray(episodes)) return false;
            var episode = episodes.find(function (candidate) { return String(candidate.id || '') === episodeId; });
            if (!episode) return false;
            streamId = String(episode.id || streamId);
            ext = String(episode.container_extension || ext);
            directUrl = providerDirectUrl(episode.direct_source, mediaBase, p.allowInsecureHttp === true);
            return true;
          });
        }
      }
    }

    // Prefer provider direct_source because custom panels can use nonstandard CDN paths.
    if (directUrl) return directUrl;
    if (!streamId || /[\\/]/.test(streamId) || !/^[A-Za-z0-9_-]{1,128}$/.test(streamId)) throw new Error('The Xtream API did not return a valid stream ID.');
    if (!/^[A-Za-z0-9]{1,12}$/.test(ext)) throw new Error('The Xtream API returned an unsupported media format.');
    return mediaBase + '/' + folder + '/' + encodePath(credentials.user) + '/' + encodePath(credentials.pass) + '/' + encodePath(streamId) + '.' + ext;
  }

  playerManager.setMessageInterceptor(cast.framework.messages.MessageType.LOAD, async function (loadRequest) {
    var p = parsePayload(loadRequest);
    if (p.type === 'xtream') {
      var actualUrl = await resolveXtreamOnTv(p);
      var key = 'urn:aurea:cast:resolved:' + String(loadRequest.requestId || Date.now()) + ':' + Math.random().toString(36).slice(2);
      resolvedMediaUrls[key] = actualUrl;
      loadRequest.media.contentId = key;
      loadRequest.media.contentType = inferContentType(actualUrl, p.contentType);
    }
    return loadRequest;
  });

  // Provider URLs (which can contain path credentials) are not broadcast as
  // the media content ID; the receiver substitutes the in-memory resolved URL.
  playerManager.setMediaUrlResolver(function (loadRequest) {
    var contentId = loadRequest && loadRequest.media && loadRequest.media.contentId;
    return (contentId && resolvedMediaUrls[contentId]) || resolveProviderUrl(loadRequest);
  });

  playerManager.setMediaPlaybackInfoHandler(function (loadRequest, defaultConfig) {
    var headers = requestHeaders(loadRequest);
    if (!Object.keys(headers).length) return defaultConfig;
    var p = parsePayload(loadRequest);
    var sourceUrl = safeHttpUrl(p.mediaUrl, p.allowInsecureHttp === true);
    var sourceOrigin = new URL(sourceUrl).origin;
    var config = Object.assign(new cast.framework.PlaybackConfig(), defaultConfig);

    function applySameOriginHeaders(requestInfo) {
      if (!requestInfo || !requestInfo.url) return;
      var requestOrigin;
      try { requestOrigin = new URL(requestInfo.url).origin; } catch (_) { return; }
      // Never send a playlist's Cookie/Authorization headers to a different CDN host.
      if (requestOrigin !== sourceOrigin) return;
      requestInfo.headers = requestInfo.headers || {};
      Object.keys(headers).forEach(function (name) { requestInfo.headers[name] = headers[name]; });
    }

    config.manifestRequestHandler = applySameOriginHeaders;
    config.segmentRequestHandler = applySameOriginHeaders;
    config.captionsRequestHandler = applySameOriginHeaders;
    return config;
  });

  context.start(new cast.framework.CastReceiverOptions());
}());
