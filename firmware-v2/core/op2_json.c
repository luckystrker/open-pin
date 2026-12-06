/* open-pin v2 control envelopes (spec-v2 section 2.3). Pure C + cJSON. */
#include "op2_json.h"

#include <stdlib.h>
#include <string.h>

#include "cJSON.h"

static const char *const TYPE_NAMES[] = {
    "unknown", "hello", "hello_ack", "audio_start", "audio_end",
    "command_confirm", "confirm_request", "tts_start", "tts_end",
    "offline_list", "sync_request", "sync_ack", "delete_session",
    "buffer_full", "link_degraded", "error",
};

const char *op2_msg_type_name(op2_msg_type_t t)
{
    if (t < OP2_MSG_UNKNOWN || t > OP2_MSG_ERROR) {
        return "unknown";
    }
    return TYPE_NAMES[t];
}

op2_msg_type_t op2_msg_type_from_name(const char *name)
{
    if (!name) {
        return OP2_MSG_UNKNOWN;
    }
    for (int i = OP2_MSG_HELLO; i <= OP2_MSG_ERROR; i++) {
        if (strcmp(name, TYPE_NAMES[i]) == 0) {
            return (op2_msg_type_t)i;
        }
    }
    return OP2_MSG_UNKNOWN;
}

const char *op2_err_name(op2_err_t e)
{
    switch (e) {
    case OP2_OK:           return "OK";
    case OP2_ERR_JSON:     return "BAD_JSON";
    case OP2_ERR_TOO_LONG: return "TOO_LONG";
    case OP2_ERR_VERSION:  return "BAD_VERSION";
    case OP2_ERR_TYPE:     return "BAD_TYPE";
    case OP2_ERR_FIELD:    return "BAD_FIELD";
    default:               return "BAD_ENVELOPE";
    }
}

/* ---------------- hex / uuid helpers ---------------- */

static const char HEX[] = "0123456789abcdef";

void op2_hex_encode(const uint8_t *in, size_t len, char *out)
{
    for (size_t i = 0; i < len; i++) {
        out[i * 2] = HEX[(in[i] >> 4) & 0x0F];
        out[i * 2 + 1] = HEX[in[i] & 0x0F];
    }
    out[len * 2] = '\0';
}

static int hex_val(char c)
{
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

bool op2_hex_decode(const char *in, uint8_t *out, size_t out_len)
{
    if (!in || !out) {
        return false;
    }
    for (size_t i = 0; i < out_len; i++) {
        int hi = hex_val(in[i * 2]);
        int lo = (hi >= 0) ? hex_val(in[i * 2 + 1]) : -1;
        if (hi < 0 || lo < 0) {
            return false;
        }
        out[i] = (uint8_t)((hi << 4) | lo);
    }
    return true;
}

void op2_uuid_to_str(const uint8_t sid[16], char out[OP2_ID_LEN])
{
    static const int GROUPS[] = { 4, 2, 2, 2, 6 };
    char hex[33];
    op2_hex_encode(sid, 16, hex);
    size_t pos = 0, src = 0;
    for (int g = 0; g < 5; g++) {
        if (g) {
            out[pos++] = '-';
        }
        for (int i = 0; i < GROUPS[g]; i++) {
            out[pos++] = hex[src++];
            out[pos++] = hex[src++];
        }
    }
    out[pos] = '\0';
}

bool op2_uuid_from_str(const char *str, uint8_t sid[16])
{
    if (!str || strlen(str) != 36) {
        return false;
    }
    char hex[33];
    size_t pos = 0;
    for (size_t i = 0; i < 36; i++) {
        if (str[i] == '-') {
            if (i != 8 && i != 13 && i != 18 && i != 23) {
                return false;
            }
            continue;
        }
        if (pos >= 32 || hex_val(str[i]) < 0) {
            return false;
        }
        hex[pos++] = str[i];
    }
    if (pos != 32) {
        return false;
    }
    hex[32] = '\0';
    return op2_hex_decode(hex, sid, 16);
}

/* ---------------- parse ---------------- */

/* Field accessors: an absent field is fine when `required` is false, but a
 * present field of the wrong JSON type is always a protocol error. */
static bool get_str(const cJSON *root, const char *key, char *buf, size_t len, bool required)
{
    const cJSON *it = cJSON_GetObjectItemCaseSensitive(root, key);
    if (!it) {
        return !required;
    }
    if (!cJSON_IsString(it) || !it->valuestring) {
        return false;
    }
    if (buf && len) {
        strncpy(buf, it->valuestring, len - 1);
        buf[len - 1] = '\0';
    }
    return true;
}

static bool get_u32(const cJSON *root, const char *key, uint32_t *out, bool required)
{
    const cJSON *it = cJSON_GetObjectItemCaseSensitive(root, key);
    if (!it) {
        return !required;
    }
    if (!cJSON_IsNumber(it) || it->valuedouble < 0 || it->valuedouble > 4294967295.0) {
        return false;
    }
    if (out) {
        *out = (uint32_t)it->valuedouble;
    }
    return true;
}

static bool get_bool(const cJSON *root, const char *key, bool *out, bool required)
{
    const cJSON *it = cJSON_GetObjectItemCaseSensitive(root, key);
    if (!it) {
        return !required;
    }
    if (!cJSON_IsBool(it)) {
        return false;
    }
    if (out) {
        *out = cJSON_IsTrue(it);
    }
    return true;
}

op2_err_t op2_msg_parse(const char *json, size_t len, op2_msg_t *out)
{
    if (out) {
        memset(out, 0, sizeof(*out));
    }
    if (!json || len == 0) {
        return OP2_ERR_JSON;
    }
    if (len > OP2_MAX_ENVELOPE) {
        return OP2_ERR_TOO_LONG;
    }
    /* cJSON_Parse needs a NUL-terminated buffer; the ATT write is not. */
    char stackbuf[OP2_MAX_ENVELOPE + 1];
    char *buf = stackbuf;
    if (len > OP2_MAX_ENVELOPE) {
        return OP2_ERR_TOO_LONG;
    }
    memcpy(buf, json, len);
    buf[len] = '\0';

    cJSON *root = cJSON_Parse(buf);
    if (!root || !cJSON_IsObject(root)) {
        if (root) {
            cJSON_Delete(root);
        }
        return OP2_ERR_JSON;
    }

    op2_err_t rc = OP2_OK;
    const cJSON *v = cJSON_GetObjectItemCaseSensitive(root, "v");
    if (!v || !cJSON_IsNumber(v) || (int)v->valuedouble != OP2_PROTO_VERSION) {
        rc = OP2_ERR_VERSION;
        goto done;
    }
    char typebuf[OP2_SHORT_LEN];
    if (!get_str(root, "type", typebuf, sizeof(typebuf), true)) {
        rc = OP2_ERR_TYPE;
        goto done;
    }
    op2_msg_type_t type = op2_msg_type_from_name(typebuf);
    if (type == OP2_MSG_UNKNOWN) {
        rc = OP2_ERR_TYPE;
        goto done;
    }
    if (out) {
        out->type = type;
    }

    /* Common optional fields, accepted on any type. */
    if (!get_str(root, "session_id", out ? out->session_id : NULL, OP2_ID_LEN, false) ||
        !get_str(root, "device_id", out ? out->device_id : NULL, OP2_ID_LEN, false) ||
        !get_str(root, "reason", out ? out->reason : NULL, OP2_SHORT_LEN, false) ||
        !get_str(root, "code", out ? out->code : NULL, OP2_SHORT_LEN, false) ||
        !get_str(root, "board", out ? out->board : NULL, OP2_SHORT_LEN, false) ||
        !get_str(root, "fw", out ? out->fw : NULL, OP2_SHORT_LEN, false)) {
        rc = OP2_ERR_FIELD;
        goto done;
    }

    switch (type) {
    case OP2_MSG_HELLO: {
        const cJSON *tok = cJSON_GetObjectItemCaseSensitive(root, "token");
        if (tok) {
            if (!cJSON_IsString(tok) || !tok->valuestring ||
                strlen(tok->valuestring) != OP2_TOKEN_HEX_LEN ||
                !op2_hex_decode(tok->valuestring, out ? out->token : (uint8_t[32]){0},
                                OP2_TOKEN_BYTES)) {
                rc = OP2_ERR_FIELD;
                goto done;
            }
            if (out) {
                out->has_token = true;
            }
        }
        {
            /* Retained so the parser matches the phone's model exactly; the
             * pin never acts on the phone's numbers, it has its own. */
            uint32_t mv = 0;
            uint32_t pct = 0;
            if (!get_u32(root, "battery_mv", &mv, false) ||
                !get_u32(root, "buffer_used_pct", &pct, false)) {
                rc = OP2_ERR_FIELD;
                goto done;
            }
            if (out) {
                out->battery_mv = (int32_t)mv;
                out->buffer_used_pct = (int32_t)pct;
            }
        }
        break;
    }
    case OP2_MSG_HELLO_ACK: {
        if (!get_bool(root, "ok", out ? &out->ok : NULL, true)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        const cJSON *cfg = cJSON_GetObjectItemCaseSensitive(root, "config");
        if (cfg) {
            if (!cJSON_IsObject(cfg)) {
                rc = OP2_ERR_FIELD;
                goto done;
            }
            if (!get_u32(cfg, "max_session_s", out ? &out->max_session_s : NULL, false)) {
                rc = OP2_ERR_FIELD;
                goto done;
            }
        }
        break;
    }
    case OP2_MSG_AUDIO_START:
        if (!get_str(root, "mode", NULL, 0, false) ||
            !get_str(root, "trigger", NULL, 0, false)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    case OP2_MSG_AUDIO_END:
        if (!get_u32(root, "chunks", out ? &out->chunks : NULL, false) ||
            !get_u32(root, "duration_ms", out ? &out->duration_ms : NULL, false) ||
            !get_bool(root, "stored_offline", out ? &out->stored_offline : NULL, false)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    case OP2_MSG_COMMAND_CONFIRM:
        if (!get_str(root, "command_id", out ? out->id : NULL, OP2_ID_LEN, true) ||
            !get_bool(root, "accepted", out ? &out->accepted : NULL, true)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    case OP2_MSG_CONFIRM_REQUEST:
        if (!get_str(root, "command_id", out ? out->id : NULL, OP2_ID_LEN, true) ||
            !get_str(root, "prompt_ru", out ? out->text : NULL, OP2_TEXT_LEN, false) ||
            !get_u32(root, "timeout_s", out ? &out->timeout_s : NULL, false)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    case OP2_MSG_TTS_START:
        if (!get_str(root, "playback_id", out ? out->id : NULL, OP2_ID_LEN, true) ||
            !get_str(root, "reason", out ? out->reason : NULL, OP2_SHORT_LEN, false) ||
            !get_bool(root, "ok", out ? &out->ok : NULL, false)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    case OP2_MSG_TTS_END:
        if (!get_str(root, "playback_id", out ? out->id : NULL, OP2_ID_LEN, true) ||
            !get_bool(root, "ok", out ? &out->ok : NULL, false)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        /* "ok" is optional: an absent field means a normal, successful end.
         * Only an explicit "ok":false is a failed pipeline. */
        if (out) {
            out->has_ok = cJSON_GetObjectItemCaseSensitive(root, "ok") != NULL;
        }
        break;
    case OP2_MSG_OFFLINE_LIST: {
        const cJSON *sessions = cJSON_GetObjectItemCaseSensitive(root, "sessions");
        if (sessions && !cJSON_IsArray(sessions)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        /* optional paging cursor (extension: one reply carries as many
         * sessions as fit in a single notification) */
        if (!get_u32(root, "offset", out ? &out->offset : NULL, false) ||
            !get_u32(root, "next", out ? &out->next : NULL, false)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    }
    case OP2_MSG_SYNC_REQUEST:
        if (!get_str(root, "session_id", out ? out->session_id : NULL, OP2_ID_LEN, true) ||
            !get_u32(root, "offset", out ? &out->offset : NULL, true)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    case OP2_MSG_SYNC_ACK:
        if (!get_str(root, "session_id", out ? out->session_id : NULL, OP2_ID_LEN, true) ||
            !get_u32(root, "received_bytes", out ? &out->received_bytes : NULL, true) ||
            !get_bool(root, "crc_ok", out ? &out->crc_ok : NULL, true)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    case OP2_MSG_DELETE_SESSION:
        if (!get_str(root, "session_id", out ? out->session_id : NULL, OP2_ID_LEN, true)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    case OP2_MSG_BUFFER_FULL:
        if (!get_u32(root, "used_pct", out ? (uint32_t *)&out->buffer_used_pct : NULL, false)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    case OP2_MSG_LINK_DEGRADED:
        if (!get_str(root, "reason", out ? out->reason : NULL, OP2_SHORT_LEN, true) ||
            !get_str(root, "action", NULL, 0, false)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    case OP2_MSG_ERROR:
        if (!get_str(root, "code", out ? out->code : NULL, OP2_SHORT_LEN, true) ||
            !get_str(root, "message", out ? out->text : NULL, OP2_TEXT_LEN, true)) {
            rc = OP2_ERR_FIELD;
            goto done;
        }
        break;
    default:
        break;
    }

done:
    cJSON_Delete(root);
    if (rc != OP2_OK && out) {
        memset(out, 0, sizeof(*out));
    }
    return rc;
}

/* ---------------- build ---------------- */

static char *finish(cJSON *root)
{
    char *s = cJSON_PrintUnformatted(root);
    cJSON_Delete(root);
    return s;
}

static cJSON *base(const char *type)
{
    cJSON *root = cJSON_CreateObject();
    cJSON_AddNumberToObject(root, "v", OP2_PROTO_VERSION);
    cJSON_AddStringToObject(root, "type", type);
    return root;
}

char *op2_json_hello(const char *device_id, const char *fw, const char *board,
                     int battery_mv, int buffer_used_pct, const char *transport,
                     const uint8_t *token, size_t token_len,
                     int low_battery_mv, int refuse_mv)
{
    cJSON *r = base("hello");
    cJSON_AddStringToObject(r, "device_id", device_id ? device_id : "");
    cJSON_AddStringToObject(r, "fw", fw ? fw : "");
    cJSON_AddStringToObject(r, "board", board ? board : "");
    cJSON_AddNumberToObject(r, "battery_mv", battery_mv);
    cJSON_AddNumberToObject(r, "buffer_used_pct", buffer_used_pct);
    cJSON_AddStringToObject(r, "transport", transport ? transport : "ble");
    /* The firmware's low-battery boundary, published so the phone does not
     * carry a second copy of the numbers. */
    cJSON_AddNumberToObject(r, "low_battery_mv", low_battery_mv);
    cJSON_AddNumberToObject(r, "refuse_mv", refuse_mv);
    if (token && token_len == OP2_TOKEN_BYTES) {
        char hex[OP2_TOKEN_HEX_LEN + 1];
        op2_hex_encode(token, token_len, hex);
        cJSON_AddStringToObject(r, "token", hex);
    }
    return finish(r);
}

char *op2_json_audio_start(const char *session_id, const char *mode, const char *trigger)
{
    cJSON *r = base("audio_start");
    cJSON_AddStringToObject(r, "session_id", session_id ? session_id : "");
    cJSON_AddStringToObject(r, "mode", mode ? mode : "dictation");
    cJSON_AddStringToObject(r, "trigger", trigger ? trigger : "button_short");
    cJSON_AddNumberToObject(r, "sample_rate", 16000);
    cJSON_AddNumberToObject(r, "bits", 16);
    cJSON_AddNumberToObject(r, "channels", 1);
    cJSON_AddStringToObject(r, "encoding", "pcm_s16le");
    return finish(r);
}

char *op2_json_audio_end(const char *session_id, uint32_t chunks, uint32_t duration_ms,
                         const char *reason, bool stored_offline)
{
    cJSON *r = base("audio_end");
    cJSON_AddStringToObject(r, "session_id", session_id ? session_id : "");
    cJSON_AddNumberToObject(r, "chunks", (double)chunks);
    cJSON_AddNumberToObject(r, "duration_ms", (double)duration_ms);
    cJSON_AddStringToObject(r, "reason", reason ? reason : "button");
    cJSON_AddBoolToObject(r, "stored_offline", stored_offline);
    return finish(r);
}

char *op2_json_command_confirm(const char *command_id, bool accepted)
{
    cJSON *r = base("command_confirm");
    cJSON_AddStringToObject(r, "command_id", command_id ? command_id : "");
    cJSON_AddBoolToObject(r, "accepted", accepted);
    return finish(r);
}

char *op2_json_offline_list(const char *sessions_json, uint32_t next_index)
{
    cJSON *r = base("offline_list");
    cJSON *arr = NULL;
    if (sessions_json && *sessions_json) {
        arr = cJSON_Parse(sessions_json);
    }
    if (!arr || !cJSON_IsArray(arr)) {
        if (arr) {
            cJSON_Delete(arr);
        }
        arr = cJSON_CreateArray();
    }
    cJSON_AddItemToObject(r, "sessions", arr);
    if (next_index > 0) {
        cJSON_AddNumberToObject(r, "next", (double)next_index);
    }
    return finish(r);
}

char *op2_json_buffer_full(int used_pct, const char *oldest_session)
{
    cJSON *r = base("buffer_full");
    cJSON_AddNumberToObject(r, "used_pct", used_pct);
    cJSON_AddStringToObject(r, "oldest_session", oldest_session ? oldest_session : "");
    return finish(r);
}

char *op2_json_link_degraded(const char *reason, const char *action)
{
    cJSON *r = base("link_degraded");
    cJSON_AddStringToObject(r, "reason", reason ? reason : "mtu_small");
    cJSON_AddStringToObject(r, "action", action ? action : "offline_buffer");
    return finish(r);
}

char *op2_json_error(const char *code, const char *message, const char *session_id)
{
    cJSON *r = base("error");
    cJSON_AddStringToObject(r, "code", code ? code : "ERROR");
    /* The envelope must fit one notification, so a long message is cut here
     * rather than producing an envelope the transport cannot send. */
    const char *msg = message ? message : "";
    char trimmed[OP2_ERROR_MSG_MAX + 1];
    if (strlen(msg) > OP2_ERROR_MSG_MAX) {
        memcpy(trimmed, msg, OP2_ERROR_MSG_MAX);
        trimmed[OP2_ERROR_MSG_MAX] = '\0';
        msg = trimmed;
    }
    cJSON_AddStringToObject(r, "message", msg);
    if (session_id && *session_id) {
        cJSON_AddStringToObject(r, "session_id", session_id);
    }
    return finish(r);
}

void op2_json_free(char *s)
{
    if (s) {
        cJSON_free(s);
    }
}
