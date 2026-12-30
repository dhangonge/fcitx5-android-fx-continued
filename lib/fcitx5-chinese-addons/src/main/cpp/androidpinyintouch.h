/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
#pragma once

#include "pinyin.h"
#include "pinyincandidate.h"
#include <algorithm>
#include <chrono>
#include <fcitx/inputpanel.h>
#include <libime/core/userlanguagemodel.h>
#include <libime/pinyin/pinyindictionary.h>
#include <libime/pinyin/pinyinencoder.h>
#include <limits>

namespace fcitx::androidpinyin {

// Only a deliberate selection may consume the original composition. No synthetic
// keystrokes and no encoding to learn from a proposed correction.
class TouchCandidate final : public CandidateWord {
public:
    TouchCandidate(PinyinEngine *engine, InputContext *ic, size_t length, std::string word)
        : CandidateWord(Text(std::move(word))), engine_(engine), owner_(ic), length_(length) {
        setComment(Text("≈"));
    }

    void select(InputContext *ic) const override {
        if (ic != owner_ || !ic->hasFocus() || engine_->instance()->inputMethodEngine(ic) != engine_ ||
            ic->capabilityFlags().testAny(CapabilityFlag::PasswordOrSensitive)) return;
        auto *state = ic->propertyFor(&engine_->factory());
        if (!state || state->mode_ != PinyinMode::Normal) return;
        auto &context = state->context_;
        if (context.useShuangpin() || context.selectedLength() || context.size() != length_ ||
            context.cursor() != length_) return;
        context.selectCustom(length_, text().toString());
        engine_->updateUI(ic);
    }

private:
    PinyinEngine *engine_;
    InputContext *owner_;
    size_t length_;
};

inline char neighbour(char key, int side) {
    for (std::string_view row : {"qwertyuiop", "asdfghjkl", "zxcvbnm"}) {
        const auto index = row.find(key);
        if (index == row.npos) continue;
        if (side == -1 && index > 0) return row[index - 1];
        if (side == 1 && index + 1 < row.size()) return row[index + 1];
    }
    return 0;
}

// Probe at most one alternate spelling with the active libime dictionary and
// model. Skip incomplete syllables: matching a partial final fans out in the trie.
inline bool suggest(PinyinEngine *engine, InputContext *ic, libime::PinyinContext &context,
                    int side, int distance, const std::function<bool()> &current) {
    using Clock = std::chrono::steady_clock;
    using Encoder = libime::PinyinEncoder;
    const auto deadline = Clock::now() + std::chrono::milliseconds(2);
    if (context.useShuangpin() || context.selectedLength() || context.cursor() != context.size() ||
        context.size() < 4 || context.size() > 16 || distance < 0 ||
        static_cast<size_t>(distance) >= context.size() ||
        !context.ime()->correctionProfile() || ic->capabilityFlags().testAny(CapabilityFlag::PasswordOrSensitive)) {
        return false;
    }
    auto list = ic->inputPanel().candidateList();
    if (!list || !list->toModifiable() || !list->toPageable() ||
        list->toPageable()->currentPage() != 0 || list->cursorIndex() != 0) return false;
    auto *words = list->toModifiable();
    const auto total = words->totalSize();
    if (total < 1 || total > 1024) return false;
    auto alternative = context.userInput();
    if (alternative.find_first_not_of("abcdefghijklmnopqrstuvwxyz") != std::string::npos) return false;
    const auto index = alternative.size() - 1 - distance;
    auto adjacent = neighbour(alternative[index], side);
    if (!adjacent) return false;
    alternative[index] = adjacent;
    auto encoded = Encoder::encodeOneUserPinyin(alternative);
    if (encoded.size() < 4 || !Encoder::isValidUserPinyin(encoded)) return false;
    for (size_t i = 1; i < encoded.size(); i += 2) {
        if (!Encoder::isValidFinal(encoded[i])) return false;
    }
    auto spelling = Encoder::decodeFullPinyin(encoded.data(), encoded.size());
    std::erase(spelling, '\'');
    if (spelling != alternative || Clock::now() >= deadline) return false;

    const auto state = context.state();
    auto *model = context.ime()->model();
    float best = std::numeric_limits<float>::lowest();
    int count = 0;
    std::string suggestion;
    context.ime()->dict()->matchWords(encoded.data(), encoded.size(),
        [&](std::string_view, std::string_view word, float cost) {
            if (++count > 48 || Clock::now() >= deadline) return false;
            const float score = model->singleWordScore(state, word) + cost;
            if (score > best) {
                suggestion = word;
                best = score;
            }
            return true;
        });
    if (suggestion.empty() || count > 48 || Clock::now() >= deadline) return false;

    // Preserve the engine's first choice, cursor, custom phrases and candidate
    // identities. A duplicate with a different selection range must not move.
    int existing = -1;
    for (int i = 0; i < total; ++i) {
        if ((i % 16) == 0 && Clock::now() >= deadline) return false;
        const auto &word = words->candidateFromAll(i);
        auto *candidate = dynamic_cast<const PinyinCandidateWord *>(&word);
        if (i < 2 && (!candidate || candidate->isCustomPhrase())) return false;
        if (word.text().toString() != suggestion) continue;
        if (i < 5 || !candidate || candidate->isCustomPhrase() ||
            candidate->selectLength() != context.size() || existing >= 0) return false;
        existing = i;
    }
    if (!current() || Clock::now() >= deadline) return false;
    if (existing >= 0) {
        words->move(existing, 1);
    } else {
        words->insert(1, std::make_unique<TouchCandidate>(engine, ic, context.size(), std::move(suggestion)));
    }
    ic->updateUserInterface(UserInterfaceComponent::InputPanel);
    return true;
}

} // namespace fcitx::androidpinyin
