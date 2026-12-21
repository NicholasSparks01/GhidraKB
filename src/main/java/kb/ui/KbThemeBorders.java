/*
 * Copyright 2026 GhidraKB contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package kb.ui;

import javax.swing.BorderFactory;
import javax.swing.border.Border;

/** Hairline separators in the theme's border color. */
final class KbThemeBorders {

    private KbThemeBorders() {
    }

    static Border topLine() {
        return BorderFactory.createMatteBorder(1, 0, 0, 0, KbTheme.border());
    }
}
