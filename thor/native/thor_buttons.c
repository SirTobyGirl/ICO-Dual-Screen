/* thor/native/thor_buttons.c: see thor_buttons.h. */
#include "thor_buttons.h"

#include <stdio.h>
#include <string.h>

#include "../../port/ui/pad_glyphs.h"

typedef struct Cap {
    const char *face, *ink, *rim;
} Cap;

/* cross, circle, square, triangle carry A, B, X, Y (pad_glyphs.h's order);
   the colours as on the handhelds, and as in Chronicle2-Dual-Screen */
static const Cap s_coloured[4] = {{"#d62828", "#ffffff", "#761616"},
                                  {"#f2c000", "#ffffff", "#856a00"},
                                  {"#1e6cd6", "#ffffff", "#103b76"},
                                  {"#34a046", "#ffffff", "#1d5826"}};
static const Cap s_white = {"#f5f5f5", "#121216", "#3c3c46"};
static const Cap s_black = {"#0f0e17", "#ffffff", "#78768a"};

/* the letters' middle lines, drawn with a pen */
static const char *const s_letter[4] = {
    "m8 17.2l4-10.4l4 10.4m-6.6-3.5h5.2",
    "m8.9 6.8v10.4h3.7c4.2 0 4.2-5.5 0-5.5h-3.7h3.2c3.8 0 3.8-4.9 0-4.9z",
    "m8.2 6.8l7.6 10.4m0-10.4l-7.6 10.4",
    "m8 6.8l4 5.4l4-5.4m-4 5.4v5",
};

static int discPath(char *out, size_t size, float r)
{
    const float k = r * 0.5523f, e = r - k;

    return snprintf(
        out, size,
        "m12 %.3fc%.3f 0 %.3f %.3f %.3f %.3fc0 %.3f %.3f %.3f %.3f %.3fc%.3f 0 %.3f %.3f "
        "%.3f %.3fc0 %.3f %.3f %.3f %.3f %.3fz",
        12.0f - r, k, r, e, r, r, k, -e, r, -r, r, -k, -r, -e, -r, -r, -k, e, -r, r, -r);
}

void thor_buttons_use(int colours)
{
    static int s_now = THOR_BUTTONS_UPSTREAM;
    char svg[1600], outer[300], inner[300];
    int i;

    if (colours == s_now) {
        return;
    }
    s_now = colours;
    discPath(outer, sizeof outer, 11.0f);
    discPath(inner, sizeof inner, 9.9f);
    for (i = 0; i < 4; i++) {
        const Cap *c = colours == THOR_BUTTONS_WHITE   ? &s_white
                       : colours == THOR_BUTTONS_BLACK ? &s_black
                                                       : &s_coloured[i];
        const int n = snprintf(
            svg, sizeof svg,
            "<svg version=\"1.2\" xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\" width=\"24\" "
            "height=\"24\"><style>.s0 { fill: %s } .s1 { fill: %s } .s2 { fill: none;stroke: %s;"
            "stroke-width: 2.1 }</style><path class=\"s0\" d=\"%s\"/><path class=\"s1\" d=\"%s\"/>"
            "<path class=\"s2\" d=\"%s\"/></svg>",
            c->rim, c->face, c->ink, outer, inner, s_letter[i]);

        if (colours == THOR_BUTTONS_UPSTREAM) {
            pad_glyphs_test_source(ICO_PAD_GLYPHS_XBOX, i, NULL, 0);
        } else if (pad_glyphs_test_source(ICO_PAD_GLYPHS_XBOX, i, svg, (size_t)n) != 1) {
            const char *why = pad_glyphs_piece_error(ICO_PAD_GLYPHS_XBOX, i);

            fprintf(stderr, "thor: button picture %d: %s\n", i, why ? why : "refused");
            pad_glyphs_test_source(ICO_PAD_GLYPHS_XBOX, i, NULL, 0);
        }
    }
}
