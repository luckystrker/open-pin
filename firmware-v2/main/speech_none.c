/* Spoken-prompt hook.
 *
 * The prompt assets belong to a later stage. This implementation only logs the
 * requested prompt, so the state machine can already emit OP2_ACT_SPOKEN_*
 * actions without a rework when the assets land. It never claims to speak.
 */
#include "op2_core.h"

#include "esp_log.h"

static const char *TAG = "speech";

static const char *prompt_name(op2_prompt_t p)
{
    switch (p) {
    case OP2_PROMPT_LOW_BATTERY: return "low_battery";
    case OP2_PROMPT_ERROR:       return "error";
    case OP2_PROMPT_NO_LINK:     return "no_link";
    case OP2_PROMPT_BUFFER_FULL: return "buffer_full";
    case OP2_PROMPT_CONFIRM:     return "confirm";
    case OP2_PROMPT_BUSY:        return "busy";
    default:                     return "unknown";
    }
}

static void say(void *ctx, op2_prompt_t prompt)
{
    (void)ctx;
    ESP_LOGI(TAG, "prompt requested: %s (no audio asset in this stage)",
             prompt_name(prompt));
}

static const op2_speech_t s_if = {
    .ctx = NULL,
    .say = say,
};

const op2_speech_t *speech_if(void)
{
    return &s_if;
}
