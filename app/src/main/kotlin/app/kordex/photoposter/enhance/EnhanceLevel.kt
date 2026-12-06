// Adapted from Auvalys 5.0.0 (GPLv3) by DAPZ.DEV — poster engine. See assets/licenses/auvalys-NOTICE.txt.
package app.kordex.photoposter.enhance

import kotlinx.serialization.Serializable

/**
 * How much the poster's photo or video background is enhanced (FEATURES.md 22.13): Mati, Tajam (the fast filter,
 * light) or HD (the fast filter, strong; a small photo also goes through the super-resolution network first).
 */
@Serializable
enum class EnhanceLevel { OFF, SHARP, HD }
