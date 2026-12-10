# Food estimates from a photo, and "Any model"

Two features of the phone app that send something to a model you choose. Both are off until you put in a
key, and both send only what you hand them, when you tap.

## Food estimates from a photo

When you log a meal with a photo, **Estimate** (beside the photo) asks a vision model what is on the plate.
The answer fills carbohydrates, fat, protein and the weight of the meal, and the foods it saw go into the
note. You correct what is wrong and save. A saved meal can be corrected later: tap it on the glucose chart,
or in the meal list, then **Correct**.

- The photo is read twice. When the two readings differ, the range stands beside the carbohydrates
  ("⚠ 60–73"), and the field holds the middle. For one breakfast photo, repeated readings gave 48 to 102 g,
  so treat the number as a starting point.
- One short line says what the model was unsure of ("whether the coffee has sugar").
- A meal whose numbers came from a photo keeps a "⚠ Photo estimate" mark.

**Setting it up:** Model tab, "Food estimates from a photo". Paste a key and tap **Save and test**. The
default service is [OpenRouter](https://openrouter.ai) with the model `qwen/qwen4-35b-a3b`; any service that
speaks the OpenAI chat-completions API works, with any model that takes pictures. One estimate cost about
0.03 cents and took 5 to 8 seconds when tried in December 2026.

**What leaves the phone:** that one photo, shrunk to at most 1024 pixels, to the service you set, when you tap
Estimate. The first time for a service the app asks. Nothing else is sent: no glucose, no name, no other
photo. With no key, nothing can be sent.

**On the chart:** a meal is a small picture in a row at the chart's foot (a plate icon when it has no photo),
with its carbohydrates beside it. Tap it for the photo and the numbers.

## Any model

A tab for trying a model on anything, health or not: a recipe from a photo, a food label read out, a plain
chat.

| The list | Adding a model | A model's page |
|---|---|---|
| <img src="images/anymodel/list.png" width="240" alt="The Any model tab with four ready examples and Add a model"> | <img src="images/anymodel/add.png" width="240" alt="The Add a model form, started from the recipe example"> | <img src="images/anymodel/model.png" width="240" alt="The page of the Recipe from a photo model: take or pick a photo, a text box, Make a recipe"> |

- **Ready examples** are added with one tap: Ask about a photo, Recipe from a photo, Read a food label, Chat.
- **Add a model** starts from an example you change. You say what you give it (photo, text), where it runs,
  and what it should do. **Test the key and model** checks the key, the model's name, and, when Photo is
  ticked, that the model takes a picture. Another service or model ID is under Advanced.
- **A model's page** is built from that description: take or pick a photo, write, send, and go on as a chat.
  Conversations are not kept after you leave the page.
- A key is kept per service, in the app's private storage, and is never part of a model's description.

**Not built yet:**

- Running an ONNX model on the phone from this tab. The form can save such an entry and says it cannot run.
  Glucose forecast models already run on the phone, from the Model tab ([prediction guide](prediction.md)).
- Sound, glucose readings and heart rate as inputs; numbers, pictures and sound as outputs. The plan is to
  read these from the model's own manifest ([model contract](model-contract.md)), not to ask the person.

## Status

Built and run on the emulator with real answers from the service (2026-12-10). Not yet seen on a real phone.
The code is in `core/.../food/`, `core/.../anymodel/`, and the phone's `AnyModelActivity.kt` and
`MainActivity.kt` (`mealDialog`). `uv run scripts/food_screenshots.py PHOTO.jpg` retakes the screens; it
needs `OPENROUTER_API_KEY` in `.env` and an emulator that reaches the internet.
