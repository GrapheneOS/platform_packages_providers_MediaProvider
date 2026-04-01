/*
 * Copyright (C) 2026 The Android Open Source Project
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

#include "page_obj.h"

#include "fpdf_edit.h"

namespace pdfClient_utils {
void GetPageObjectsOfType(FPDF_PAGE page, const std::unordered_set<int>& types,
                          std::vector<FPDF_PAGEOBJECT>* page_objects) {
    const int object_count = FPDFPage_CountObjects(page);

    for (int index = 0; index < object_count; ++index) {
        // Do NOT use ScopedFPDFPageObject here. The page retains ownership.
        FPDF_PAGEOBJECT page_object = FPDFPage_GetObject(page, index);

        int type = FPDFPageObj_GetType(page_object);
        if (types.find(type) != types.end()) {
            page_objects->push_back(page_object);
        }
    }
}

void SetPageObjectsVisibility(std::span<const FPDF_PAGEOBJECT> page_objects, bool visible) {
    for (const auto& page_object : page_objects) {
        FPDFPageObj_SetIsActive(page_object, visible);
    }
}
}  // namespace pdfClient_utils
