/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
#pragma once

#include <functional>
#include <fcitx/addoninstance.h>
#include <fcitx/inputmethodengine.h>
#include <fcitx/text.h>

FCITX_ADDON_DECLARE_FUNCTION(AndroidPinyin, panel,
                             fcitx::Text(fcitx::InputMethodEngine *, fcitx::InputContext *))
FCITX_ADDON_DECLARE_FUNCTION(AndroidPinyin, move,
                             bool(fcitx::InputMethodEngine *, fcitx::InputContext *,
                                  const std::string &, int))
FCITX_ADDON_DECLARE_FUNCTION(AndroidPinyin, touch,
                             bool(fcitx::InputMethodEngine *, fcitx::InputContext *,
                                  int, int, const std::function<bool()> &))
