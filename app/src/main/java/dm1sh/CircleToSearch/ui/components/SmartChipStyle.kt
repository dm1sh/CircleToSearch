/*
 *  * Copyright (C) 2026 dm1sh
 *  *
 *  * This program is free software: you can redistribute it and/or modify
 *  * it under the terms of the GNU General Public License as published by
 *  * the Free Software Foundation, either version 3 of the License, or
 *  * (at your option) any later version.
 */

package dm1sh.CircleToSearch.ui.components

import dm1sh.CircleToSearch.data.SmartChipKind

/** Maps a detected entity to the chip category used by the display preferences. */
fun SmartEntity.chipKind(): SmartChipKind? = when (this) {
    is SmartEntity.QrCode -> SmartChipKind.Qr
    is SmartEntity.Url -> SmartChipKind.Link
    is SmartEntity.Email -> SmartChipKind.Email
    is SmartEntity.Phone -> SmartChipKind.Phone
    is SmartEntity.Upi -> SmartChipKind.Upi
    else -> null
}
