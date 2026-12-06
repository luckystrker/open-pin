/* open-pin v2 control envelopes (spec-v2 section 2.3, characteristic AA02).
 *
 * Every envelope is a JSON object with "v":2 and a "type" string. Fifteen
 * types exist; the pin owns the pin->phone ones and the phone owns the rest:
 *
 *   pin -> phone : hello, audio_start, audio_end, command_confirm,
 *                  offline_list (reply), buffer_full, link_degraded, error
 *   phone -> pin : hello_ack, confirm_request, tts_start, tts_end,
 *                  offline_list (request), sync_request, sync_ack,
 *                  delete_session
 *
 * NOTE (erratum): the contract's `hello` example carries no token while
 * section 2.4 requires the app token in `hello`. The pin therefore accepts an
 * optional "token" field (64 hex chars = 32 bytes) and requires it whenever a
 * token has been provisioned.
 *
 * Pure C + cJSON -> host-unit-testable.
 */
#ifndef OPENPIN_V2_JSON_H
#define OPENPIN_V2_JSON_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#define OP2_PROTO_VERSION   2
#define OP2_MAX_ENVELOPE    1024  /* bytes; longer control writes are rejected */
#define OP2_TOKEN_BYTES     32
#define OP2_TOKEN_HEX_LEN   (OP2_TOKEN_BYTES * 2)
#define OP2_ID_LEN          40    /* uuid4 string + NUL */
#define OP2_TEXT_LEN        256
#define OP2_SHORT_LEN       32
/* A control envelope travels in one ATT notification, so it can never exceed
 * the negotiated MTU minus the 3-byte ATT header. Every pin -> phone envelope
 * this firmware builds stays inside this budget; `offline_list` is paginated
 * and `error` truncates its message for exactly this reason. */
#define OP2_CTRL_MAX_BYTES  244
/* Longest error message that keeps the worst-case error envelope (31-char
 * code + 36-char session id) inside OP2_CTRL_MAX_BYTES. */
#define OP2_ERROR_MSG_MAX   96

typedef enum {
    OP2_MSG_UNKNOWN = 0,
    OP2_MSG_HELLO,
    OP2_MSG_HELLO_ACK,
    OP2_MSG_AUDIO_START,
    OP2_MSG_AUDIO_END,
    OP2_MSG_COMMAND_CONFIRM,
    OP2_MSG_CONFIRM_REQUEST,
    OP2_MSG_TTS_START,
    OP2_MSG_TTS_END,
    OP2_MSG_OFFLINE_LIST,
    OP2_MSG_SYNC_REQUEST,
    OP2_MSG_SYNC_ACK,
    OP2_MSG_DELETE_SESSION,
    OP2_MSG_BUFFER_FULL,
    OP2_MSG_LINK_DEGRADED,
    OP2_MSG_ERROR
} op2_msg_type_t;

typedef enum {
    OP2_OK = 0,
    OP2_ERR_JSON,        /* not parseable JSON */
    OP2_ERR_TOO_LONG,    /* envelope exceeds OP2_MAX_ENVELOPE */
    OP2_ERR_VERSION,     /* "v" missing or not 2 */
    OP2_ERR_TYPE,        /* "type" missing or unknown */
    OP2_ERR_FIELD        /* a required field is missing or has the wrong type */
} op2_err_t;

typedef struct {
    op2_msg_type_t type;
    char     session_id[OP2_ID_LEN];
    char     id[OP2_ID_LEN];        /* command_id / playback_id */
    char     device_id[OP2_ID_LEN];
    char     text[OP2_TEXT_LEN];    /* prompt / message */
    char     reason[OP2_SHORT_LEN];
    char     code[OP2_SHORT_LEN];
    char     board[OP2_SHORT_LEN];
    char     fw[OP2_SHORT_LEN];
    uint32_t offset;
    uint32_t next;
    uint32_t received_bytes;
    uint32_t chunks;
    uint32_t duration_ms;
    uint32_t timeout_s;
    uint32_t max_session_s;
    int32_t  battery_mv;
    int32_t  buffer_used_pct;
    bool     ok;
    bool     has_ok;               /* "ok" was present in the envelope */
    bool     accepted;
    bool     crc_ok;
    bool     stored_offline;
    bool     has_token;
    uint8_t  token[OP2_TOKEN_BYTES];
} op2_msg_t;

const char *op2_msg_type_name(op2_msg_type_t t);
op2_msg_type_t op2_msg_type_from_name(const char *name);
const char *op2_err_name(op2_err_t e);

/* Strict decode. On failure `out` is zeroed and the reason is returned. */
op2_err_t op2_msg_parse(const char *json, size_t len, op2_msg_t *out);

/* ---- builders (pin -> phone); caller frees with op2_json_free ----
 * `hello` carries the firmware's own low-battery boundary (low_battery_mv /
 * refuse_mv) so the phone does not keep a second copy of the numbers. The pin
 * does not echo the app token back: the token is a secret the phone
 * provisioned, and section 2.4 requires it in the phone -> pin `hello`, which
 * the pin enforces. */
char *op2_json_hello(const char *device_id, const char *fw, const char *board,
                     int battery_mv, int buffer_used_pct, const char *transport,
                     const uint8_t *token, size_t token_len,
                     int low_battery_mv, int refuse_mv);
char *op2_json_audio_start(const char *session_id, const char *mode, const char *trigger);
char *op2_json_audio_end(const char *session_id, uint32_t chunks, uint32_t duration_ms,
                         const char *reason, bool stored_offline);
char *op2_json_command_confirm(const char *command_id, bool accepted);
/* `next_index` > 0 adds "next":N, telling the phone to ask again from N. */
char *op2_json_offline_list(const char *sessions_json, uint32_t next_index);
char *op2_json_buffer_full(int used_pct, const char *oldest_session);
char *op2_json_link_degraded(const char *reason, const char *action);
char *op2_json_error(const char *code, const char *message, const char *session_id);

void op2_json_free(char *s);

/* ---- helpers ---- */
/* 16 raw bytes <-> 36-char uuid4 string (8-4-4-4-12, lowercase hex). */
void op2_uuid_to_str(const uint8_t sid[16], char out[OP2_ID_LEN]);
bool op2_uuid_from_str(const char *str, uint8_t sid[16]);
void op2_hex_encode(const uint8_t *in, size_t len, char *out);   /* out: 2*len+1 */
bool op2_hex_decode(const char *in, uint8_t *out, size_t out_len);

#endif /* OPENPIN_V2_JSON_H */
