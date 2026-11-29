package com.ayurust.app.ui

import com.ayurust.data.model.ChatKind

/**
 * Author labels belong to conversation groups only. Basic groups, megagroups
 * and forums all map to [ChatKind.GROUP]; channels stay broadcast.
 */
fun shouldShowSenderNames(kind: ChatKind?): Boolean = kind == ChatKind.GROUP
