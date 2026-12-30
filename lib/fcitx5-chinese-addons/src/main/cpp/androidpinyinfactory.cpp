/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
#include "androidpinyin.h"
#include "androidpinyintouch.h"
#include "pinyin.h"
#include <algorithm>
#include <fcitx-utils/utf8.h>
#include <fcitx/addonfactory.h>
#include <fcitx/inputpanel.h>

namespace fcitx {
namespace {

PinyinState *activeState(InputMethodEngine *engine, InputContext *ic) {
    auto *pinyin = static_cast<PinyinEngine *>(engine);
    if (!ic->hasFocus() || pinyin->instance()->inputMethodEngine(ic) != engine) {
        return nullptr;
    }
    auto *state = ic->propertyFor(&pinyin->factory());
    if (!state || state->mode_ != PinyinMode::Normal || state->context_.empty() ||
        state->context_.selected()) {
        return nullptr;
    }
    return state;
}

class ReadPanel final : public AddonFunctionAdaptorErasure<IAndroidPinyin::panel::Signature> {
public:
    Text callback(InputMethodEngine *engine, InputContext *ic) override {
        auto *state = activeState(engine, ic);
        if (!state) return {};
        const auto &panel = ic->inputPanel();
        if (!panel.preedit().empty()) return panel.preedit();

        // ComposingPinyin only provides a client preedit, whose cursor may be pinned to 0.
        auto [text, cursor] = state->context_.preeditWithCursor();
        if (text.empty() || panel.clientPreedit().toString() != text) return {};
        Text result(std::move(text));
        result.setCursor(static_cast<int>(cursor));
        return result;
    }
};

// Probe only unselected input. In libime this changes the cached cursor, without
// decoding or cancelling selected words. Only the final position triggers a UI update.
size_t inputBoundary(libime::PinyinContext &context, const std::string &text, size_t target) {
    size_t lo = context.selectedLength();
    size_t hi = context.size();
    if (target >= utf8::length(text)) return hi;
    if (target <= utf8::length(context.selectedSentence())) return lo;
    auto coordinate = [&context](size_t raw) {
        context.setCursor(raw);
        auto [display, cursor] = context.preeditWithCursor();
        return cursor ? utf8::length(display, 0, cursor) : size_t(0);
    };
    while (hi - lo > 1) {
        const auto mid = lo + (hi - lo) / 2;
        const auto point = coordinate(mid);
        if (point == target) return mid;
        if (point < target) lo = mid;
        else hi = mid;
    }
    // Both sides of an automatic space resolve to the same input boundary.
    const auto left = coordinate(lo);
    const auto right = coordinate(hi);
    return (right > target && target - left <= right - target) ? lo : hi;
}

class MovePanelCursor final : public AddonFunctionAdaptorErasure<IAndroidPinyin::move::Signature> {
public:
    bool callback(InputMethodEngine *engine, InputContext *ic,
                  const std::string &expected, int position) override {
        auto *state = activeState(engine, ic);
        if (!state || position < 0) return false;
        auto &context = state->context_;
        const auto text = context.preedit();
        if (text != expected || static_cast<size_t>(position) > utf8::length(text)) return false;
        const auto old = context.cursor();
        const auto next = inputBoundary(context, text, position);
        context.setCursor(next);
        if (old != next) static_cast<PinyinEngine *>(engine)->updateUI(ic);
        return true;
    }
};

class SuggestTouch final : public AddonFunctionAdaptorErasure<IAndroidPinyin::touch::Signature> {
public:
    bool callback(InputMethodEngine *engine, InputContext *ic, int side, int distance,
                  const std::function<bool()> &current) override {
        auto *state = activeState(engine, ic);
        if (!state) return false;
        return androidpinyin::suggest(static_cast<PinyinEngine *>(engine), ic, state->context_,
                                      side, distance, current);
    }
};

class AndroidPinyinFactory final : public AddonFactory {
public:
    AddonInstance *create(AddonManager *manager) override {
        registerDomain("fcitx5-chinese-addons", FCITX_INSTALL_LOCALEDIR);
        auto engine = std::make_unique<PinyinEngine>(manager->instance());
        engine->registerCallback(IAndroidPinyin::panel::Name::data(), &panel_);
        engine->registerCallback(IAndroidPinyin::move::Name::data(), &move_);
        engine->registerCallback(IAndroidPinyin::touch::Name::data(), &touch_);
        return engine.release();
    }

private:
    ReadPanel panel_;
    MovePanelCursor move_;
    SuggestTouch touch_;
};

} // namespace
} // namespace fcitx

FCITX_ADDON_FACTORY_V2(pinyin, fcitx::AndroidPinyinFactory)
