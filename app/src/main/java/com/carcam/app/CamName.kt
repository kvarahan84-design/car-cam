package com.carcam.app

/** A readable name for a USB cam. Generic ones often leave the maker or the product blank. */
object CamName {
    fun of(maker: String?, product: String?, vendorId: Int, productId: Int): String {
        val made = maker?.trim().orEmpty()
        val named = product?.trim().orEmpty()
        val name = when {
            named.isEmpty() -> if (made.isEmpty()) "USB camera" else "$made camera"
            made.isEmpty() || named.contains(made, ignoreCase = true) || made.equals("generic", true) -> named
            else -> "$made $named"
        }
        return "%s (%04x:%04x)".format(name, vendorId, productId)
    }
}
