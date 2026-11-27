/*
 * Copyright (c) 2022. Proton AG
 *
 * This file is part of ProtonVPN.
 *
 * ProtonVPN is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * ProtonVPN is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with ProtonVPN.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.protonvpn.android.vpn

import android.content.Intent
import dagger.Reusable
import javax.inject.Inject

fun interface VpnPermissionDelegate {
    /**
     * Calls VpnService.prepare(). Note: if the app already has VPN permission, this will stop any other active VPN.
     */
    fun prepareVpnPermission(): Intent?

    fun onPermissionGranted() {}
}

@Reusable
class VpnServicePermissionDelegate @Inject constructor(
    private val lastKnownVpnPermission: LastKnownVpnPermission,
) : VpnPermissionDelegate {
    // The proxy has no VpnService, so the VPN permission is never needed.
    override fun prepareVpnPermission(): Intent? {
        lastKnownVpnPermission.update(hasPermission = true)
        return null
    }

    // No need for onPermissionDenied: prepareVpnPermission() has already stored the permission as missing.
    override fun onPermissionGranted() {
        lastKnownVpnPermission.update(hasPermission = true)
    }
}
