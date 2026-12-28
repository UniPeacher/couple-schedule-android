/* 线条小狗 · 两人日程 — 离线独立版 Native Bridge
 * 加载顺序：必须在 app.js / settings_ui.js / cycle2.js / trips.js 之前引入。
 * 职责：
 *  1. 标记 window.__LOCAL_STANDALONE__ = true，禁用 appassets.androidplatform.net 上的 Service Worker；
 *  2. 将同源 /api/* 的 fetch 与 XMLHttpRequest（含二进制 POST /api/diaries/upload）转发给 Kotlin AndroidApp.apiRequestAsync，
 *     保留 /img/*、/photos/*、媒体 GET 等流式资源走 WebViewClient.shouldInterceptRequest；
 *  3. 提供 window.__onNativeApiResponse / window.__onLocalSyncUpdate / window.__setSyncStatus 回调；
 *  4. 在「设置」页面自动注入匹配暖奶油/草莓粉配色的「💞 云端同步与备份」卡片与状态徽标。
 */
(function () {
  "use strict";

  window.__LOCAL_STANDALONE__ = true;

  var ORIGIN = window.location.origin;
  var IS_APP_ASSETS = /^https?:\/\/appassets\.androidplatform\.net$/i.test(ORIGIN);

  // ---- 1. 禁用本地 APK 环境下的 Service Worker（静态资源已在安装包内） ----
  if (IS_APP_ASSETS || window.__LOCAL_STANDALONE__) {
    try {
      if ("serviceWorker" in navigator && navigator.serviceWorker) {
        if (typeof navigator.serviceWorker.getRegistrations === "function") {
          navigator.serviceWorker.getRegistrations().then(function (regs) {
            regs.forEach(function (r) { try { r.unregister(); } catch (e) {} });
          }).catch(function () {});
        }
        var noopRegister = function () {
          return Promise.resolve({
            scope: "/",
            unregister: function () { return Promise.resolve(true); },
            update: function () { return Promise.resolve(); }
          });
        };
        try {
          Object.defineProperty(navigator.serviceWorker, "register", {
            value: noopRegister,
            configurable: true,
            writable: true
          });
        } catch (e) {
          navigator.serviceWorker.register = noopRegister;
        }
      }
    } catch (e) {}
  }

  // 拦截遗留 /ntfy/ 链接点击，避免无意义的外部/旧接口跳转
  document.addEventListener("click", function (e) {
    var a = e.target && e.target.closest ? e.target.closest("a[href]") : null;
    if (!a) return;
    var href = a.getAttribute("href") || "";
    if (/^\/ntfy(\/|$)/i.test(href)) {
      e.preventDefault();
      e.stopPropagation();
    }
  }, true);

  // ---- 2. 工具函数：Base64 分块编解码 & URL 路由判断 ----
  function bytesToBase64(bytes) {
    var u8 = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
    var chunkSize = 0x8000;
    var chunks = [];
    for (var i = 0; i < u8.length; i += chunkSize) {
      var sub = u8.subarray(i, Math.min(i + chunkSize, u8.length));
      chunks.push(String.fromCharCode.apply(null, sub));
    }
    return btoa(chunks.join(""));
  }

  function base64ToBytes(b64) {
    if (!b64) return new Uint8Array(0);
    var bin = atob(b64);
    var len = bin.length;
    var out = new Uint8Array(len);
    for (var i = 0; i < len; i++) {
      out[i] = bin.charCodeAt(i);
    }
    return out;
  }

  function resolveSameOriginUrl(rawUrl) {
    try {
      var u = new URL(String(rawUrl), window.location.href);
      if (u.origin !== ORIGIN) return null;
      return u;
    } catch (e) {
      return null;
    }
  }

  function isLegacyNtfy(urlObj) {
    return !!(urlObj && /^\/ntfy(\/|$)/i.test(urlObj.pathname));
  }

  function isMediaGetPath(pathname) {
    return /^\/(photos?|img|media)(\/|$)/i.test(pathname) ||
      /^\/api\/(diaries\/(media|file)|media|photos?)(\/|$)/i.test(pathname);
  }

  function shouldInterceptApi(urlObj, method) {
    if (!urlObj) return false;
    if (urlObj.pathname.indexOf("/api/") !== 0) return false;
    var m = (method || "GET").toUpperCase();
    // 媒体流式 GET 交给 WebViewClient.shouldInterceptRequest（支持 Range 与边下边播）
    if (m === "GET" && isMediaGetPath(urlObj.pathname)) return false;
    return true;
  }

  function normalizeHeaders(headersInit) {
    var obj = {};
    if (!headersInit) return obj;
    try {
      if (typeof Headers !== "undefined" && headersInit instanceof Headers) {
        headersInit.forEach(function (v, k) { obj[k] = v; });
      } else if (Array.isArray(headersInit)) {
        headersInit.forEach(function (pair) {
          if (pair && pair.length >= 2) obj[String(pair[0])] = String(pair[1]);
        });
      } else if (typeof headersInit === "object") {
        Object.keys(headersInit).forEach(function (k) {
          if (headersInit[k] !== undefined && headersInit[k] !== null) {
            obj[k] = String(headersInit[k]);
          }
        });
      }
    } catch (e) {}
    return obj;
  }

  function hasHeader(headersObj, name) {
    var target = name.toLowerCase();
    return Object.keys(headersObj).some(function (k) { return k.toLowerCase() === target; });
  }

  function getHeader(headersObj, name) {
    var target = name.toLowerCase();
    var keys = Object.keys(headersObj);
    for (var i = 0; i < keys.length; i++) {
      if (keys[i].toLowerCase() === target) return headersObj[keys[i]];
    }
    return null;
  }

  function encodeFormData(formData) {
    var boundary = "----CoupleSchedBoundary" + Date.now().toString(16) + Math.random().toString(16).slice(2);
    var enc = new TextEncoder();
    var parts = [];
    var tasks = [];

    formData.forEach(function (value, key) {
      var safeKey = String(key).replace(/"/g, '\\"');
      if (typeof Blob !== "undefined" && value instanceof Blob) {
        var fileName = (typeof File !== "undefined" && value instanceof File && value.name) ? value.name : "blob";
        var safeFile = String(fileName).replace(/"/g, '\\"');
        var mime = value.type || "application/octet-stream";
        var head = "--" + boundary + "\r\n" +
          'Content-Disposition: form-data; name="' + safeKey + '"; filename="' + safeFile + '"\r\n' +
          "Content-Type: " + mime + "\r\n\r\n";
        var index = parts.length;
        parts.push(null);
        tasks.push(value.arrayBuffer().then(function (buf) {
          parts[index] = [enc.encode(head), new Uint8Array(buf), enc.encode("\r\n")];
        }));
      } else {
        var textPart = "--" + boundary + "\r\n" +
          'Content-Disposition: form-data; name="' + safeKey + '"\r\n\r\n' +
          String(value) + "\r\n";
        parts.push([enc.encode(textPart)]);
      }
    });

    return Promise.all(tasks).then(function () {
      var tail = enc.encode("--" + boundary + "--\r\n");
      var total = tail.length;
      parts.forEach(function (group) {
        group.forEach(function (arr) { total += arr.length; });
      });
      var merged = new Uint8Array(total);
      var offset = 0;
      parts.forEach(function (group) {
        group.forEach(function (arr) {
          merged.set(arr, offset);
          offset += arr.length;
        });
      });
      merged.set(tail, offset);
      return {
        contentType: "multipart/form-data; boundary=" + boundary,
        base64: bytesToBase64(merged)
      };
    });
  }

  function encodeBody(body, headersObj) {
    if (body === null || body === undefined) {
      return Promise.resolve({ bodyType: "empty", payload: "", totalBytes: 0 });
    }
    if (typeof body === "string") {
      return Promise.resolve({ bodyType: "text", payload: body, totalBytes: body.length });
    }
    if (typeof URLSearchParams !== "undefined" && body instanceof URLSearchParams) {
      if (!hasHeader(headersObj, "Content-Type")) {
        headersObj["Content-Type"] = "application/x-www-form-urlencoded;charset=UTF-8";
      }
      var str = body.toString();
      return Promise.resolve({ bodyType: "text", payload: str, totalBytes: str.length });
    }
    if (typeof FormData !== "undefined" && body instanceof FormData) {
      return encodeFormData(body).then(function (res) {
        headersObj["Content-Type"] = res.contentType;
        return { bodyType: "base64", payload: res.base64, totalBytes: Math.floor(res.base64.length * 0.75) };
      });
    }
    if (typeof ArrayBuffer !== "undefined" && body instanceof ArrayBuffer) {
      return Promise.resolve({
        bodyType: "base64",
        payload: bytesToBase64(new Uint8Array(body)),
        totalBytes: body.byteLength
      });
    }
    if (typeof ArrayBuffer !== "undefined" && ArrayBuffer.isView && ArrayBuffer.isView(body)) {
      var view = new Uint8Array(body.buffer, body.byteOffset, body.byteLength);
      return Promise.resolve({
        bodyType: "base64",
        payload: bytesToBase64(view),
        totalBytes: view.byteLength
      });
    }
    if (typeof Blob !== "undefined" && body instanceof Blob) {
      if (!hasHeader(headersObj, "Content-Type")) {
        headersObj["Content-Type"] = body.type || "application/octet-stream";
      }
      return body.arrayBuffer().then(function (buf) {
        return {
          bodyType: "base64",
          payload: bytesToBase64(new Uint8Array(buf)),
          totalBytes: buf.byteLength
        };
      });
    }
    var fallback = String(body);
    return Promise.resolve({ bodyType: "text", payload: fallback, totalBytes: fallback.length });
  }

  // ---- 3. 异步原生 API 通道（解决 shouldInterceptRequest 无法读取 POST body 的问题） ----
  var reqSeq = 0;
  var pendingRequests = Object.create(null);
  var REQUEST_TIMEOUT_MS = 120000;

  function hasNativeApi() {
    return !!(window.AndroidApp && typeof window.AndroidApp.apiRequestAsync === "function");
  }

  function dispatchNativeRequest(method, pathWithQuery, headersObj, bodyType, payload, onSent) {
    return new Promise(function (resolve, reject) {
      if (!hasNativeApi()) {
        reject(new Error("AndroidApp.apiRequestAsync unavailable"));
        return;
      }
      var reqId = "api_" + (++reqSeq) + "_" + Date.now();
      var timer = setTimeout(function () {
        if (pendingRequests[reqId]) {
          delete pendingRequests[reqId];
          reject(new TypeError("Local API request timed out"));
        }
      }, REQUEST_TIMEOUT_MS);

      pendingRequests[reqId] = {
        resolve: resolve,
        reject: reject,
        timer: timer
      };

      try {
        window.AndroidApp.apiRequestAsync(
          reqId,
          method,
          pathWithQuery,
          JSON.stringify(headersObj || {}),
          bodyType || "empty",
          payload || ""
        );
        if (typeof onSent === "function") onSent();
      } catch (err) {
        clearTimeout(timer);
        delete pendingRequests[reqId];
        reject(err);
      }
    });
  }

  function isNullBodyStatus(status) {
    return (status >= 100 && status < 200) || status === 204 || status === 205 || status === 304;
  }

  window.__onNativeApiResponse = function (reqId, status, contentType, bodyText, extraHeadersJson) {
    var entry = pendingRequests[reqId];
    if (!entry) return;
    delete pendingRequests[reqId];
    clearTimeout(entry.timer);

    try {
      var code = Number(status);
      if (!code) {
        entry.reject(new TypeError("Network request failed"));
        return;
      }

      var rawHeaders = {};
      if (extraHeadersJson) {
        try {
          var parsed = typeof extraHeadersJson === "string" ? JSON.parse(extraHeadersJson) : extraHeadersJson;
          if (parsed && typeof parsed === "object") rawHeaders = parsed;
        } catch (e) {}
      }
      if (contentType && !hasHeader(rawHeaders, "Content-Type")) {
        rawHeaders["Content-Type"] = String(contentType);
      }

      var encoding = (getHeader(rawHeaders, "X-Body-Encoding") || getHeader(rawHeaders, "X-Native-Encoding") || "").toLowerCase();
      var isBase64 = encoding === "base64";
      Object.keys(rawHeaders).forEach(function (k) {
        var lk = k.toLowerCase();
        if (lk === "x-body-encoding" || lk === "x-native-encoding") delete rawHeaders[k];
      });

      var bodyBytes = null;
      var textValue = "";
      if (!isNullBodyStatus(code)) {
        if (isBase64) {
          bodyBytes = base64ToBytes(bodyText || "");
        } else {
          textValue = bodyText !== null && bodyText !== undefined ? String(bodyText) : "";
        }
      }

      entry.resolve({
        status: code,
        contentType: contentType || getHeader(rawHeaders, "Content-Type") || "",
        headers: rawHeaders,
        isBase64: isBase64,
        bodyBytes: bodyBytes,
        bodyText: textValue
      });
    } catch (err) {
      entry.reject(err);
    }
  };

  function toFetchResponse(nativeRes) {
    var headers = new Headers();
    Object.keys(nativeRes.headers || {}).forEach(function (k) {
      try { headers.set(k, String(nativeRes.headers[k])); } catch (e) {}
    });
    var body = null;
    if (!isNullBodyStatus(nativeRes.status)) {
      body = nativeRes.isBase64 ? nativeRes.bodyBytes : nativeRes.bodyText;
    }
    return new Response(body, { status: nativeRes.status, headers: headers });
  }

  // ---- 4. 拦截 window.fetch ----
  var origFetch = typeof window.fetch === "function" ? window.fetch.bind(window) : null;
  if (origFetch) {
    window.fetch = function (input, init) {
      var isReq = typeof Request !== "undefined" && input instanceof Request;
      var rawUrl = isReq ? input.url : input;
      var urlObj = resolveSameOriginUrl(rawUrl);

      if (isLegacyNtfy(urlObj)) {
        return Promise.resolve(new Response(JSON.stringify({ ok: true, skipped: true }), {
          status: 200,
          headers: { "Content-Type": "application/json; charset=utf-8" }
        }));
      }

      var method = ((init && init.method) || (isReq && input.method) || "GET").toUpperCase();
      if (!hasNativeApi() || !shouldInterceptApi(urlObj, method)) {
        return origFetch(input, init);
      }

      var signal = (init && init.signal) || (isReq && input.signal) || null;
      if (signal && signal.aborted) {
        return Promise.reject(new DOMException("The operation was aborted.", "AbortError"));
      }

      var headersObj = Object.assign(
        {},
        isReq ? normalizeHeaders(input.headers) : {},
        init && init.headers ? normalizeHeaders(init.headers) : {}
      );

      var bodyPromise;
      if (init && Object.prototype.hasOwnProperty.call(init, "body")) {
        bodyPromise = encodeBody(init.body, headersObj);
      } else if (isReq && method !== "GET" && method !== "HEAD") {
        bodyPromise = input.clone().arrayBuffer().then(function (buf) {
          return buf.byteLength
            ? { bodyType: "base64", payload: bytesToBase64(new Uint8Array(buf)), totalBytes: buf.byteLength }
            : { bodyType: "empty", payload: "", totalBytes: 0 };
        }).catch(function () {
          return { bodyType: "empty", payload: "", totalBytes: 0 };
        });
      } else {
        bodyPromise = Promise.resolve({ bodyType: "empty", payload: "", totalBytes: 0 });
      }

      var pathWithQuery = urlObj.pathname + urlObj.search;
      return bodyPromise.then(function (encoded) {
        return dispatchNativeRequest(method, pathWithQuery, headersObj, encoded.bodyType, encoded.payload);
      }).then(toFetchResponse);
    };
  }

  // ---- 5. 拦截 XMLHttpRequest（关键：app.js 上传手账照片使用 XHR POST /api/diaries/upload） ----
  var OriginalXHR = window.XMLHttpRequest;
  if (typeof OriginalXHR === "function") {
    function PatchedXHR() {
      var real = new OriginalXHR();
      var state = {
        intercept: false,
        legacyNtfy: false,
        method: "GET",
        urlObj: null,
        headers: {},
        async: true,
        aborted: false,
        responseType: "",
        readyState: 0,
        status: 0,
        statusText: "",
        responseText: "",
        response: null,
        respHeaders: {},
        timeout: 0,
        withCredentials: false,
        listeners: {},
        uploadListeners: {},
        upload: null
      };

      function createEvent(type, extra) {
        var ev = { type: type, target: proxy, currentTarget: proxy };
        if (extra) Object.keys(extra).forEach(function (k) { ev[k] = extra[k]; });
        return ev;
      }

      function emit(targetObj, propName, ev) {
        if (typeof targetObj[propName] === "function") {
          try { targetObj[propName].call(targetObj, ev); } catch (e) {}
        }
        var bucket = (targetObj === uploadObj ? state.uploadListeners : state.listeners)[ev.type];
        if (bucket && bucket.length) {
          bucket.slice().forEach(function (fn) {
            try { fn.call(targetObj, ev); } catch (e) {}
          });
        }
      }

      function addEvt(map, type, fn) {
        if (typeof fn !== "function") return;
        if (!map[type]) map[type] = [];
        if (map[type].indexOf(fn) === -1) map[type].push(fn);
      }

      function remEvt(map, type, fn) {
        if (!map[type]) return;
        var idx = map[type].indexOf(fn);
        if (idx >= 0) map[type].splice(idx, 1);
      }

      var uploadObj = {
        onprogress: null,
        onload: null,
        onerror: null,
        onloadstart: null,
        onloadend: null,
        addEventListener: function (type, fn) {
          if (state.intercept) addEvt(state.uploadListeners, type, fn);
          else real.upload.addEventListener(type, fn);
        },
        removeEventListener: function (type, fn) {
          if (state.intercept) remEvt(state.uploadListeners, type, fn);
          else real.upload.removeEventListener(type, fn);
        }
      };
      state.upload = uploadObj;

      function emitUploadProgress(loaded, total) {
        var t = Math.max(total || 1, 1);
        var l = Math.min(Math.max(loaded || 0, 0), t);
        var ev = createEvent("progress", { loaded: l, total: t, lengthComputable: true });
        ev.target = uploadObj;
        ev.currentTarget = uploadObj;
        emit(uploadObj, "onprogress", ev);
      }

      function setReadyState(rs) {
        state.readyState = rs;
        emit(proxy, "onreadystatechange", createEvent("readystatechange"));
      }

      function statusReason(code) {
        if (code === 200) return "OK";
        if (code === 201) return "Created";
        if (code === 204) return "No Content";
        if (code === 400) return "Bad Request";
        if (code === 401) return "Unauthorized";
        if (code === 403) return "Forbidden";
        if (code === 404) return "Not Found";
        if (code === 413) return "Payload Too Large";
        if (code >= 500) return "Internal Server Error";
        return "";
      }

      function buildResponsePayload(nativeRes) {
        var rt = (state.responseType || "").toLowerCase();
        var text = nativeRes.isBase64 ? "" : (nativeRes.bodyText || "");
        state.responseText = rt === "" || rt === "text" ? (nativeRes.isBase64 ? "" : text) : "";
        if (rt === "json") {
          try {
            var jsonSrc = nativeRes.isBase64
              ? new TextDecoder().decode(nativeRes.bodyBytes || new Uint8Array(0))
              : text;
            state.response = jsonSrc ? JSON.parse(jsonSrc) : null;
          } catch (e) {
            state.response = null;
          }
        } else if (rt === "arraybuffer") {
          if (nativeRes.isBase64) {
            state.response = (nativeRes.bodyBytes || new Uint8Array(0)).buffer;
          } else {
            state.response = new TextEncoder().encode(text).buffer;
          }
        } else if (rt === "blob") {
          var part = nativeRes.isBase64 ? (nativeRes.bodyBytes || new Uint8Array(0)) : text;
          state.response = new Blob([part], { type: nativeRes.contentType || "application/octet-stream" });
        } else {
          state.response = nativeRes.isBase64 ? "" : text;
        }
      }

      var proxy = {
        UNSENT: 0,
        OPENED: 1,
        HEADERS_RECEIVED: 2,
        LOADING: 3,
        DONE: 4,
        onreadystatechange: null,
        onloadstart: null,
        onprogress: null,
        onload: null,
        onerror: null,
        onabort: null,
        ontimeout: null,
        onloadend: null,
        get upload() { return state.intercept ? uploadObj : real.upload; },
        get readyState() { return state.intercept || state.legacyNtfy ? state.readyState : real.readyState; },
        get status() { return state.intercept || state.legacyNtfy ? state.status : real.status; },
        get statusText() { return state.intercept || state.legacyNtfy ? state.statusText : real.statusText; },
        get responseText() { return state.intercept || state.legacyNtfy ? state.responseText : real.responseText; },
        get response() { return state.intercept || state.legacyNtfy ? state.response : real.response; },
        get responseType() { return state.responseType; },
        set responseType(v) {
          state.responseType = v || "";
          try { real.responseType = state.responseType; } catch (e) {}
        },
        get timeout() { return state.timeout; },
        set timeout(v) {
          state.timeout = v;
          try { real.timeout = v; } catch (e) {}
        },
        get withCredentials() { return state.withCredentials; },
        set withCredentials(v) {
          state.withCredentials = !!v;
          try { real.withCredentials = !!v; } catch (e) {}
        },
        open: function (method, url, asyncFlag) {
          var urlObj = resolveSameOriginUrl(url);
          state.method = (method || "GET").toUpperCase();
          state.urlObj = urlObj;
          state.async = asyncFlag !== false;
          state.headers = {};
          state.aborted = false;
          state.legacyNtfy = isLegacyNtfy(urlObj);
          state.intercept = !state.legacyNtfy && hasNativeApi() && shouldInterceptApi(urlObj, state.method);

          if (state.intercept || state.legacyNtfy) {
            state.status = 0;
            state.statusText = "";
            state.responseText = "";
            state.response = null;
            state.respHeaders = {};
            setReadyState(1);
          } else {
            real.open.apply(real, arguments);
          }
        },
        setRequestHeader: function (name, value) {
          if (state.intercept) {
            state.headers[name] = String(value);
          } else if (!state.legacyNtfy) {
            real.setRequestHeader(name, value);
          }
        },
        getResponseHeader: function (name) {
          if (state.intercept || state.legacyNtfy) {
            return getHeader(state.respHeaders, name);
          }
          return real.getResponseHeader(name);
        },
        getAllResponseHeaders: function () {
          if (state.intercept || state.legacyNtfy) {
            return Object.keys(state.respHeaders).map(function (k) {
              return k.toLowerCase() + ": " + state.respHeaders[k];
            }).join("\r\n");
          }
          return real.getAllResponseHeaders();
        },
        overrideMimeType: function (mime) {
          if (!state.intercept && !state.legacyNtfy && real.overrideMimeType) {
            real.overrideMimeType(mime);
          }
        },
        abort: function () {
          if (state.intercept) {
            state.aborted = true;
            state.readyState = 4;
            emit(proxy, "onabort", createEvent("abort"));
            emit(proxy, "onloadend", createEvent("loadend"));
          } else if (!state.legacyNtfy) {
            real.abort();
          }
        },
        addEventListener: function (type, fn) {
          if (state.intercept || state.legacyNtfy) addEvt(state.listeners, type, fn);
          else real.addEventListener(type, fn);
        },
        removeEventListener: function (type, fn) {
          if (state.intercept || state.legacyNtfy) remEvt(state.listeners, type, fn);
          else real.removeEventListener(type, fn);
        },
        send: function (body) {
          if (state.legacyNtfy) {
            setTimeout(function () {
              state.status = 200;
              state.statusText = "OK";
              state.respHeaders = { "Content-Type": "application/json; charset=utf-8" };
              buildResponsePayload({ isBase64: false, bodyText: '{"ok":true,"skipped":true}', contentType: "application/json" });
              setReadyState(4);
              emit(proxy, "onload", createEvent("load"));
              emit(proxy, "onloadend", createEvent("loadend"));
            }, 0);
            return;
          }

          if (!state.intercept) {
            // 同步挂载常规 XHR 事件回调
            ["onreadystatechange", "onloadstart", "onprogress", "onload", "onerror", "onabort", "ontimeout", "onloadend"].forEach(function (ev) {
              if (typeof proxy[ev] === "function") real[ev] = proxy[ev].bind(real);
            });
            real.send(body);
            return;
          }

          var pathWithQuery = state.urlObj.pathname + state.urlObj.search;
          emit(proxy, "onloadstart", createEvent("loadstart"));
          emit(uploadObj, "onloadstart", createEvent("loadstart"));

          encodeBody(body, state.headers).then(function (encoded) {
            if (state.aborted) return;
            var total = encoded.totalBytes || 1;
            emitUploadProgress(Math.max(1, Math.floor(total * 0.15)), total);
            return dispatchNativeRequest(
              state.method,
              pathWithQuery,
              state.headers,
              encoded.bodyType,
              encoded.payload,
              function () {
                if (!state.aborted) emitUploadProgress(Math.max(1, Math.floor(total * 0.5)), total);
              }
            ).then(function (nativeRes) {
              if (state.aborted) return;
              emitUploadProgress(total, total);
              emit(uploadObj, "onload", createEvent("load", { loaded: total, total: total, lengthComputable: true }));
              emit(uploadObj, "onloadend", createEvent("loadend", { loaded: total, total: total, lengthComputable: true }));

              state.status = nativeRes.status;
              state.statusText = statusReason(nativeRes.status);
              state.respHeaders = nativeRes.headers || {};
              setReadyState(2);
              setReadyState(3);
              buildResponsePayload(nativeRes);
              setReadyState(4);
              emit(proxy, "onload", createEvent("load"));
              emit(proxy, "onloadend", createEvent("loadend"));
            });
          }).catch(function () {
            if (state.aborted) return;
            state.status = 0;
            state.statusText = "";
            setReadyState(4);
            emit(uploadObj, "onerror", createEvent("error"));
            emit(proxy, "onerror", createEvent("error"));
            emit(proxy, "onloadend", createEvent("loadend"));
          });
        }
      };

      return proxy;
    }

    PatchedXHR.UNSENT = 0;
    PatchedXHR.OPENED = 1;
    PatchedXHR.HEADERS_RECEIVED = 2;
    PatchedXHR.LOADING = 3;
    PatchedXHR.DONE = 4;
    window.XMLHttpRequest = PatchedXHR;
  }

  // ---- 6. 同步状态管理 & UI 样式注入（自适应浅色 / 深色主题） ----
  var syncState = { state: "offline", label: "离线本地" };
  var STATE_DEFAULTS = {
    synced: "已同步",
    syncing: "同步中…",
    offline: "离线本地",
    error: "同步异常"
  };

  function injectStyles() {
    if (document.getElementById("cs-native-bridge-style")) return;
    var style = document.createElement("style");
    style.id = "cs-native-bridge-style";
    style.textContent = [
      ".cs-sync-pill{display:inline-flex;align-items:center;gap:5px;border:1.5px solid var(--line-strong,#eddcc8);",
      "background:var(--bg-card,#fffefc);color:var(--ink-secondary,#5a4638);border-radius:999px;",
      "padding:4px 9px;font-size:11px;font-weight:700;line-height:1.2;cursor:pointer;flex-shrink:0;",
      "box-shadow:var(--shadow-sm,0 2px 8px rgba(139,92,44,.06));transition:transform .12s ease,opacity .15s ease;}",
      ".cs-sync-pill:active{transform:scale(.96);}",
      ".cs-sync-dot{width:7px;height:7px;border-radius:50%;flex:none;background:var(--ink-light,#b4a394);}",
      ".cs-sync-pill[data-sync-state='synced'] .cs-sync-dot{background:var(--free-accent,#10b981);box-shadow:0 0 0 2px var(--free-bg,#eefcf4);}",
      ".cs-sync-pill[data-sync-state='syncing'] .cs-sync-dot{background:var(--dog-a,#ea8a15);animation:csSyncPulse 1.1s ease-in-out infinite;}",
      ".cs-sync-pill[data-sync-state='error'] .cs-sync-dot{background:var(--dog-b,#ff6088);box-shadow:0 0 0 2px var(--dog-b-bg,#fff1f4);}",
      ".cs-sync-pill[data-sync-state='offline'] .cs-sync-dot{background:var(--ink-light,#b4a394);}",
      "@media(max-width:440px){.cs-sync-pill-txt{display:none;}.cs-sync-pill{padding:5px 7px;}}",
      "@keyframes csSyncPulse{0%,100%{opacity:1;transform:scale(1);}50%{opacity:.45;transform:scale(.82);}}",

      "#st-cloud-sync{border-color:var(--dog-b-bd,#fecad6);}",
      "#st-cloud-sync>summary{background:linear-gradient(135deg,var(--dog-b-bg,#fff1f4) 0%,var(--bg-card,#fffefc) 72%);}",
      ".cs-sync-badge{display:inline-flex;align-items:center;gap:5px;padding:3px 9px;border-radius:999px;",
      "font-size:11px;font-weight:700;background:var(--bg-card-subtle,#fff8f0);color:var(--ink-muted,#877464);",
      "border:1px solid var(--line-strong,#eddcc8);vertical-align:middle;margin-left:6px;}",
      ".cs-sync-badge[data-sync-state='synced']{background:var(--free-bg,#eefcf4);color:var(--free-text,#065f46);border-color:var(--free-bd,#86efac);}",
      ".cs-sync-badge[data-sync-state='syncing']{background:var(--dog-a-bg,#fff8eb);color:var(--dog-a-text,#964805);border-color:var(--dog-a-bd,#fed7aa);}",
      ".cs-sync-badge[data-sync-state='error']{background:var(--dog-b-bg,#fff1f4);color:var(--dog-b-text,#a61c3c);border-color:var(--dog-b-bd,#fecad6);}",
      ".cs-sync-btn-pri{background:var(--dog-b,#ff6088)!important;color:#fff!important;border-color:var(--dog-b,#ff6088)!important;font-weight:700;}",
      ".cs-sync-btn-pri:active{background:var(--dog-b-hover,#ff4774)!important;}"
    ].join("");
    (document.head || document.documentElement).appendChild(style);
  }

  function openPairing() {
    if (window.AndroidApp && typeof window.AndroidApp.openPairingSettings === "function") {
      window.AndroidApp.openPairingSettings();
    } else if (typeof window.toast === "function") {
      window.toast("当前环境不支持原生配对设置");
    }
  }

  function openBackup() {
    if (window.AndroidApp && typeof window.AndroidApp.openBackupDialog === "function") {
      window.AndroidApp.openBackupDialog();
    } else if (typeof window.toast === "function") {
      window.toast("当前环境不支持原生备份对话框");
    }
  }

  function applyStatusToDom() {
    document.querySelectorAll("[data-sync-pill]").forEach(function (pill) {
      pill.setAttribute("data-sync-state", syncState.state);
      pill.setAttribute("title", "同步状态：" + syncState.label + "（点按管理配对）");
      var txt = pill.querySelector(".cs-sync-pill-txt");
      if (txt) txt.textContent = syncState.label;
    });
    var badge = document.getElementById("csSyncCardBadge");
    if (badge) {
      badge.setAttribute("data-sync-state", syncState.state);
      var dot = badge.querySelector(".cs-sync-dot");
      badge.textContent = "";
      if (dot) badge.appendChild(dot);
      else {
        var newDot = document.createElement("span");
        newDot.className = "cs-sync-dot";
        badge.appendChild(newDot);
      }
      badge.appendChild(document.createTextNode(syncState.label));
    }
    var summarySmall = document.getElementById("csSyncCardSummary");
    if (summarySmall) {
      summarySmall.textContent = "状态：" + syncState.label + " · 扫码配对 / 自建 Cloudflare / ZIP 备份";
    }
  }

  window.__setSyncStatus = function (state, label) {
    var s = STATE_DEFAULTS[state] ? state : "offline";
    syncState = {
      state: s,
      label: label ? String(label) : STATE_DEFAULTS[s]
    };
    injectStyles();
    applyStatusToDom();
  };

  function ensureTopbarPill() {
    var actions = document.querySelector(".topbar .top-actions");
    if (!actions || actions.querySelector("[data-sync-pill]")) return;
    if (!window.AndroidApp || typeof window.AndroidApp.openPairingSettings !== "function") return;
    var pill = document.createElement("button");
    pill.type = "button";
    pill.className = "cs-sync-pill";
    pill.setAttribute("data-sync-pill", "1");
    pill.setAttribute("data-sync-state", syncState.state);
    pill.setAttribute("aria-label", "同步状态与配对设置");
    pill.innerHTML = '<span class="cs-sync-dot"></span><span class="cs-sync-pill-txt"></span>';
    pill.addEventListener("click", function (e) {
      e.preventDefault();
      e.stopPropagation();
      openPairing();
    });
    actions.insertBefore(pill, actions.firstChild);
    applyStatusToDom();
  }

  function ensureSettingsCard() {
    var container = document.getElementById("settingsContent");
    if (!container) return;
    if (document.getElementById("st-cloud-sync")) return;
    // 等 settings_ui.js 渲染完分组再插入，避免插在“正在加载…”骨架前被覆盖
    if (!container.querySelector(".st-group")) return;

    var card = document.createElement("details");
    card.className = "st-group";
    card.id = "st-cloud-sync";
    card.open = true;
    card.innerHTML =
      '<summary>' +
        '<span>' +
          '<strong>💞 云端同步与备份<span class="cs-sync-badge" id="csSyncCardBadge" data-sync-state="' + syncState.state + '"><span class="cs-sync-dot"></span></span></strong>' +
          '<small id="csSyncCardSummary">状态：' + syncState.label + ' · 扫码配对 / 自建 Cloudflare / ZIP 备份</small>' +
        '</span>' +
        '<span class="st-chevron">⌄</span>' +
      '</summary>' +
      '<div class="st-body">' +
        '<p class="st-note">数据优先保存在手机本地 SQLite，断网也可随时记录。开启实时同步后，所有内容在离开设备前通过 <strong>AES-256-GCM 端到端加密</strong>，中继服务器仅存储密文。</p>' +
        '<div class="st-actions">' +
          '<button type="button" class="p-btn cs-sync-btn-pri" id="csBtnPairing">💞 配对与同步服务器</button>' +
          '<button type="button" class="p-btn" id="csBtnBackup">📦 备份与恢复 (ZIP)</button>' +
        '</div>' +
      '</div>';

    var anchor = document.getElementById("st-appearance");
    if (anchor && anchor.parentNode === container) {
      container.insertBefore(card, anchor.nextSibling);
    } else {
      container.insertBefore(card, container.firstChild);
    }

    var btnPairing = document.getElementById("csBtnPairing");
    var btnBackup = document.getElementById("csBtnBackup");
    if (btnPairing) btnPairing.addEventListener("click", openPairing);
    if (btnBackup) btnBackup.addEventListener("click", openBackup);
    applyStatusToDom();
  }

  function startDomObserver() {
    injectStyles();
    ensureTopbarPill();
    ensureSettingsCard();
    var target = document.getElementById("app") || document.body;
    if (!target || typeof MutationObserver !== "function") return;
    var obs = new MutationObserver(function () {
      ensureTopbarPill();
      ensureSettingsCard();
      maybeFlushDeferredSync();
    });
    obs.observe(target, { childList: true, subtree: true });
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", startDomObserver);
  } else {
    startDomObserver();
  }

  // ---- 7. 接收 Kotlin WebSocket 实时同步更新，无感刷新且不破坏弹窗/滚动位置 ----
  var syncRefreshTimer = null;
  var pendingDeferredRefresh = false;
  var lastToastAt = 0;

  var TABLE_LABELS = {
    events: "日程",
    comments: "留言",
    diaries: "手账",
    diary_media: "照片",
    messages: "消息",
    wishes: "心愿",
    trips: "旅行清单",
    trip_items: "旅行清单",
    anniversaries: "纪念日",
    cycle: "周期记录",
    cycle2: "周期记录",
    settings: "设置",
    users: "昵称设置"
  };

  function parseTables(tablesJson) {
    if (!tablesJson) return [];
    try {
      var parsed = typeof tablesJson === "string" ? JSON.parse(tablesJson) : tablesJson;
      if (Array.isArray(parsed)) return parsed.map(String);
      if (parsed && Array.isArray(parsed.tables)) return parsed.tables.map(String);
    } catch (e) {}
    return [];
  }

  function formatTablesHint(tables) {
    var seen = {};
    var names = [];
    tables.forEach(function (t) {
      var key = String(t).toLowerCase();
      var label = TABLE_LABELS[key];
      if (!label) {
        if (key.indexOf("cycle") === 0) label = "周期记录";
        else if (key.indexOf("trip") === 0) label = "旅行清单";
        else if (key.indexOf("diary") === 0) label = "手账";
      }
      if (label && !seen[label]) {
        seen[label] = true;
        names.push(label);
      }
    });
    if (!names.length) return "已同步对方的新动态 💕";
    if (names.length > 2) return "已同步" + names.slice(0, 2).join("、") + "等更新 💕";
    return "已同步对方更新的" + names.join("和") + " 💕";
  }

  function isUiBusy() {
    if (document.querySelector(".overlay.show")) return true;
    if (typeof window.Settings !== "undefined" && window.Settings && typeof window.Settings.isDirty === "function") {
      try { if (window.Settings.isDirty()) return true; } catch (e) {}
    }
    return false;
  }

  function performSilentRefresh() {
    if (typeof window.invalidateContentCaches === "function") {
      try { window.invalidateContentCaches(); } catch (e) {}
    } else {
      try {
        Object.keys(localStorage).forEach(function (k) {
          if (k.indexOf("sched_week_") === 0 || k.indexOf("sched_month_") === 0) {
            localStorage.removeItem(k);
          }
        });
      } catch (e) {}
    }

    var sx = window.scrollX || 0;
    var sy = window.scrollY || 0;

    function restoreScroll() {
      setTimeout(function () {
        try { window.scrollTo(sx, sy); } catch (e) {}
      }, 40);
    }

    if (typeof window.load === "function") {
      try {
        var res = window.load({ silent: true });
        if (res && typeof res.then === "function") {
          res.then(restoreScroll, restoreScroll);
        } else {
          restoreScroll();
        }
        return;
      } catch (e) {}
    }
    if (typeof window.render === "function") {
      try { window.render(); } catch (e) {}
      restoreScroll();
    }
  }

  function maybeFlushDeferredSync() {
    if (!pendingDeferredRefresh || isUiBusy()) return;
    pendingDeferredRefresh = false;
    performSilentRefresh();
  }

  function safeToast(msg) {
    var now = Date.now();
    if (now - lastToastAt < 3000) return;
    lastToastAt = now;
    if (typeof window.toast === "function") {
      try { window.toast(msg); } catch (e) {}
    }
  }

  window.__onLocalSyncUpdate = function (tablesJson) {
    var tables = parseTables(tablesJson);
    if (syncRefreshTimer) clearTimeout(syncRefreshTimer);
    syncRefreshTimer = setTimeout(function () {
      syncRefreshTimer = null;
      if (isUiBusy()) {
        pendingDeferredRefresh = true;
        safeToast("对方刚刚更新了内容，完成后自动刷新 💕");
        return;
      }
      performSilentRefresh();
      safeToast(formatTablesHint(tables));
    }, 250);
  };
})();
