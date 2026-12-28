/*
 * Copyright (C) 2025 Jacob Wysko
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see https://www.gnu.org/licenses/.
 */

package org.wysko.midis2jam2.util

import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.stream.Collectors

/**
 * Given a string containing the path to a resource file, retrieves the contents of the file and returns it as a
 * string.
 *
 * @param file the file to read
 * @return the contents
 */
expect fun resourceToString(file: String): String

/**
 * Reads a resource file, such as a picture.
 *
 * @param file the file to read
 * @return its contents, or `null` if there is no such file
 */
expect fun resourceToBytes(file: String): ByteArray?
